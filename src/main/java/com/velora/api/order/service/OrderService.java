package com.velora.api.order.service;

import com.velora.api.audit.domain.AuditAction;
import com.velora.api.audit.service.AuditService;
import com.velora.api.common.dto.PageResponse;
import com.velora.api.common.exception.BusinessException;
import com.velora.api.common.exception.ErrorCode;
import com.velora.api.common.util.PhoneNormalizer;
import com.velora.api.inventory.service.ReservationService;
import com.velora.api.invoice.service.InvoiceService;
import com.velora.api.shipping.service.ShippingBreakdownJson;
import com.velora.api.order.domain.CustomerOrder;
import com.velora.api.order.domain.FulfillmentStatus;
import com.velora.api.order.domain.OrderItem;
import com.velora.api.order.domain.OrderStatusHistory;
import com.velora.api.order.domain.PaymentStatus;
import com.velora.api.order.domain.StatusKind;
import com.velora.api.order.dto.OrderItemResponse;
import com.velora.api.order.dto.OrderResponse;
import com.velora.api.order.dto.OrderSummaryResponse;
import com.velora.api.order.repository.OrderRepository;
import com.velora.api.order.repository.OrderStatusHistoryRepository;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Reading orders and moving them through their lifecycle.
 *
 * <p>Status changes go through {@link OrderStatusMachine}, and every one of them
 * writes a history row. The order's own status column is a cache of the latest
 * entry; the history is the record.
 */
@Service
public class OrderService {

    private static final Logger log = LoggerFactory.getLogger(OrderService.class);

    private static final Sort NEWEST_FIRST = Sort.by(Sort.Order.desc("placedAt"), Sort.Order.desc("id"));

    private final OrderRepository orderRepository;
    private final OrderStatusHistoryRepository historyRepository;
    private final OrderStatusMachine statusMachine;
    private final ReservationService reservationService;
    private final InvoiceService invoiceService;
    private final ShippingBreakdownJson shippingBreakdownJson;
    private final AuditService auditService;

    public OrderService(OrderRepository orderRepository,
                        OrderStatusHistoryRepository historyRepository,
                        OrderStatusMachine statusMachine,
                        ReservationService reservationService,
                        InvoiceService invoiceService,
                        ShippingBreakdownJson shippingBreakdownJson,
                        AuditService auditService) {
        this.orderRepository = orderRepository;
        this.historyRepository = historyRepository;
        this.statusMachine = statusMachine;
        this.reservationService = reservationService;
        this.invoiceService = invoiceService;
        this.shippingBreakdownJson = shippingBreakdownJson;
        this.auditService = auditService;
    }

    // ------------------------------------------------------------- customer view

    @Transactional(readOnly = true)
    public PageResponse<OrderSummaryResponse> listForCustomer(Long customerId,
                                                              Pageable pageable,
                                                              String locale) {
        Page<CustomerOrder> page =
                orderRepository.findByCustomerIdOrderByPlacedAtDesc(customerId, pageable);
        return PageResponse.from(page, order -> toSummary(order, locale));
    }

    /**
     * One customer's order. Scoped by customer id, not just order number.
     *
     * <p>Fetching by number alone would let anyone read anyone's order — which is
     * also why order numbers carry a random suffix rather than being sequential.
     */
    @Transactional(readOnly = true)
    public OrderResponse getForCustomer(Long customerId, String orderNumber, String locale) {
        CustomerOrder order = orderRepository
                .findByOrderNumberAndCustomerId(orderNumber, customerId)
                .orElseThrow(() -> new BusinessException(ErrorCode.ORDER_NOT_FOUND));
        return toResponse(order, locale, false);
    }

    @Transactional(readOnly = true)
    public OrderResponse getForAdmin(Long orderId, String locale) {
        CustomerOrder order = orderRepository.findWithItemsById(orderId)
                .orElseThrow(() -> new BusinessException(ErrorCode.ORDER_NOT_FOUND));
        return toResponse(order, locale);
    }

    // ------------------------------------------------------------------- admin

    /**
     * Newest first unless the caller asks for another sort — the same on every path. Without an
     * ORDER BY the unfiltered list came back in whatever order SQL Server chose (in practice
     * oldest first) while the filtered ones were newest first. The id breaks ties between
     * orders placed in the same millisecond, so paging never repeats or skips a row.
     */
    @Transactional(readOnly = true)
    public PageResponse<OrderSummaryResponse> listForAdmin(String status, String phone,
                                                           Pageable pageable, String locale) {
        Pageable ordered = pageable.getSort().isSorted() ? pageable
                : PageRequest.of(pageable.getPageNumber(), pageable.getPageSize(), NEWEST_FIRST);
        Page<CustomerOrder> page;

        if (phone != null && !phone.isBlank()) {
            String normalized = PhoneNormalizer.toE164(phone);
            page = orderRepository.findByContactPhone(normalized == null ? phone : normalized, ordered);
        } else if (status != null && !status.isBlank()) {
            page = orderRepository.findByFulfillmentStatus(parseFulfillment(status), ordered);
        } else {
            page = orderRepository.findAll(ordered);
        }
        return PageResponse.from(page, order -> toSummary(order, locale));
    }

    // -------------------------------------------------------- status transitions

    /**
     * Moves an order forward. The machine decides what is legal; a note is required
     * for the outcomes a human will need explained later.
     */
    @Transactional
    public OrderResponse changeFulfillmentStatus(Long orderId, String rawStatus,
                                                 String note, Long actorId, String locale) {
        CustomerOrder order = load(orderId);
        FulfillmentStatus from = order.getFulfillmentStatus();
        FulfillmentStatus to = parseFulfillment(rawStatus);

        statusMachine.requireTransition(from, to);

        /*
         * Waiting for a date, then processing without one, makes the waiting meaningless — so
         * it is refused. Its own error code on purpose: the move IS allowed, a date is missing,
         * and a generic "not allowed" would send staff looking for a problem with the order.
         * CONFIRMED to PROCESSING directly never needs a date: scheduling is optional.
         */
        if (from == FulfillmentStatus.AWAITING_SCHEDULE && to == FulfillmentStatus.PROCESSING
                && order.getScheduledDeliveryAt() == null) {
            throw new BusinessException(ErrorCode.DELIVERY_NOT_SCHEDULED);
        }

        if (requiresNote(to) && (note == null || note.isBlank())) {
            throw new BusinessException(ErrorCode.VALIDATION_FAILED,
                    "A reason is required when marking an order as %s".formatted(to));
        }

        order.setFulfillmentStatus(to);
        order.touch();
        applyTimestamps(order, to);

        // Stock effects of the move.
        switch (to) {
            case SHIPPED ->
                // The hold becomes a real reduction. On hand and reserved both drop.
                    reservationService.commitForOrder(order.getId(), actorId);
            case CANCELLED, RETURNED_TO_SELLER ->
                // Not yet shipped, or came straight back — return the units.
                    releaseIfStillHeld(order);
            default -> { }
        }

        // The order row must exist with its new status before the invoice snapshots
        // it, so this flush comes before issuing.
        orderRepository.saveAndFlush(order);

        if (to == FulfillmentStatus.PROCESSING || to == FulfillmentStatus.SHIPPED
                || to == FulfillmentStatus.OUT_FOR_DELIVERY || to == FulfillmentStatus.DELIVERED) {
            /*
             * Invoices are issued when the order is being prepared for shipping (PROCESSING), so the
             * printed invoice goes out with the goods and is handed to the customer on delivery.
             * The later statuses are listed too for orders that were already past PROCESSING when
             * this rule changed; issuing is idempotent, so an order keeps its one invoice.
             *
             * Inside the same transaction on purpose: if numbering fails, the move is not
             * recorded either, and the two stay consistent.
             */
            invoiceService.issueForOrder(order.getId());
        } else if (to == FulfillmentStatus.CANCELLED || to == FulfillmentStatus.RETURNED_TO_SELLER) {
            // The sale did not happen (cancelled while packing, or refused and brought back):
            // void its invoice. The number stays consumed and the cancelled invoice stays on record.
            invoiceService.voidForOrder(order.getId(), "Order " + to.name()
                    + (note == null || note.isBlank() ? "" : ": " + note), actorId);
        }

        historyRepository.save(OrderStatusHistory.of(order, StatusKind.FULFILLMENT,
                from.name(), to.name(), note, actorId));

        log.info("Order {} moved {} -> {}{}", order.getOrderNumber(), from, to,
                note == null ? "" : " (" + note + ")");

        /*
         * Re-read before building the response.
         *
         * The stock operations above run native UPDATEs with clearAutomatically, which
         * empties the persistence context so later reads see the new quantities. The
         * side effect is that `order` and its items are now detached, and any lazy
         * association they still hold can no longer be initialised.
         *
         * The session is still open, so a fresh fetch comes back fully managed. One
         * extra query, and far more robust than trying to remember which associations
         * were touched before the clear.
         */
        return toResponse(load(orderId), locale);
    }

    /**
     * Sets or moves the delivery appointment agreed with the customer.
     *
     * <p>Allowed from confirmation until delivery — including after a failed attempt, when
     * rescheduling is the whole point — and refused for an order not yet confirmed or already
     * finished. Setting a date does NOT change the status: an order in AWAITING_SCHEDULE stays
     * there until staff move it on, which they can now do (it needs this date).
     *
     * <p>Audited, old and new: the appointment is a commitment made to the customer, and the
     * order only keeps the latest one. Saving the same instant again changes and records
     * nothing.
     */
    @Transactional
    public OrderResponse scheduleDelivery(Long orderId, OffsetDateTime scheduledAt, String note,
                                          Long actorId, String locale) {
        CustomerOrder order = load(orderId);
        FulfillmentStatus status = order.getFulfillmentStatus();

        if (!status.canBeScheduled()) {
            throw new BusinessException(ErrorCode.ORDER_NOT_SCHEDULABLE,
                    status == FulfillmentStatus.PENDING
                            ? "Confirm the order before setting its delivery date"
                            : "A %s order cannot be given a delivery date".formatted(status));
        }
        if (!scheduledAt.toInstant().isAfter(Instant.now())) {
            throw new BusinessException(ErrorCode.VALIDATION_FAILED,
                    "The delivery date and time must be in the future");
        }

        OffsetDateTime previous = order.getScheduledDeliveryAt();
        boolean changed = previous == null || !previous.toInstant().equals(scheduledAt.toInstant());
        if (changed) {
            order.setScheduledDeliveryAt(scheduledAt);
            order.touch();
            orderRepository.save(order);

            auditService.record(AuditAction.ORDER_DELIVERY_SCHEDULED, "ORDER", order.getId(),
                    order.getOrderNumber(),
                    previous == null ? null : cairoIso(previous), cairoIso(scheduledAt),
                    note, actorId);
            log.info("Order {} delivery scheduled for {} (was {})", order.getOrderNumber(),
                    scheduledAt, previous);
        }
        return toResponse(load(orderId), locale);
    }

    /** Both ends of an audit entry in one form, whatever offset each was stored or sent with. */
    private static String cairoIso(OffsetDateTime value) {
        return DateTimeFormatter.ISO_OFFSET_DATE_TIME.format(
                value.atZoneSameInstant(ZoneId.of("Africa/Cairo")));
    }

    @Transactional
    public OrderResponse changePaymentStatus(Long orderId, PaymentStatus to,
                                             String note, Long actorId, String locale) {
        CustomerOrder order = load(orderId);
        PaymentStatus from = order.getPaymentStatus();

        statusMachine.requireTransition(from, to);

        order.setPaymentStatus(to);
        order.touch();

        historyRepository.save(OrderStatusHistory.of(order, StatusKind.PAYMENT,
                from.name(), to.name(), note, actorId));

        orderRepository.save(order);
        log.info("Order {} payment {} -> {}", order.getOrderNumber(), from, to);

        return toResponse(load(orderId), locale);
    }

    /** COD phone confirmation. Records who confirmed and when. */
    @Transactional
    public OrderResponse confirm(Long orderId, String note, Long actorId, String locale) {
        return changeFulfillmentStatus(orderId, FulfillmentStatus.CONFIRMED.name(),
                note == null ? "Confirmed by phone" : note, actorId, locale);
    }

    /**
     * Customer-initiated cancellation.
     *
     * <p>Ownership is checked here rather than in the controller: an order id from
     * someone else's account must behave exactly like one that does not exist.
     */
    @Transactional
    public OrderResponse cancelByCustomer(Long customerId, String orderNumber,
                                          String reason, String locale) {
        CustomerOrder order = orderRepository
                .findByOrderNumberAndCustomerId(orderNumber, customerId)
                .orElseThrow(() -> new BusinessException(ErrorCode.ORDER_NOT_FOUND));

        if (!order.isCancellable()) {
            throw new BusinessException(ErrorCode.ORDER_CANNOT_BE_CANCELLED,
                    "The order is already %s".formatted(order.getFulfillmentStatus()));
        }

        order.setCancelReason(reason);
        return changeFulfillmentStatus(order.getId(), FulfillmentStatus.CANCELLED.name(),
                reason == null ? "Cancelled by customer" : reason, customerId, locale);
    }

    @Transactional
    public OrderResponse cancelByStaff(Long orderId, String reason, Long actorId,
                                       String locale) {
        CustomerOrder order = load(orderId);
        order.setCancelReason(reason);
        return changeFulfillmentStatus(orderId, FulfillmentStatus.CANCELLED.name(),
                reason == null ? "Cancelled by staff" : reason, actorId, locale);
    }

    // ------------------------------------------------------------------ internal

    /**
     * These outcomes get read months later by someone trying to understand what
     * happened, so they cannot be recorded without an explanation.
     */
    private boolean requiresNote(FulfillmentStatus status) {
        return status == FulfillmentStatus.DELIVERY_FAILED
                || status == FulfillmentStatus.REFUSED_ON_DELIVERY
                || status == FulfillmentStatus.CANCELLED
                || status == FulfillmentStatus.RETURNED_TO_SELLER;
    }

    private void releaseIfStillHeld(CustomerOrder order) {
        // After shipment the hold is already committed, so there is nothing to give
        // back — the goods physically left. Returned stock re-enters through the
        // returns flow, after inspection.
        if (!order.getFulfillmentStatus().isDispatched()
                || order.getShippedAt() == null) {
            reservationService.releaseForOrder(order.getId());
        }
    }

    private void applyTimestamps(CustomerOrder order, FulfillmentStatus to) {
        OffsetDateTime now = OffsetDateTime.now(ZoneOffset.UTC);
        switch (to) {
            case CONFIRMED -> order.setConfirmedAt(now);
            case SHIPPED -> order.setShippedAt(now);
            case DELIVERED -> order.setDeliveredAt(now);
            case CANCELLED -> order.setCancelledAt(now);
            default -> { }
        }
    }

    private FulfillmentStatus parseFulfillment(String raw) {
        try {
            return FulfillmentStatus.valueOf(raw.toUpperCase());
        } catch (IllegalArgumentException ex) {
            throw new BusinessException(ErrorCode.INVALID_PARAMETER,
                    "Unknown order status: " + raw);
        }
    }

    private CustomerOrder load(Long orderId) {
        return orderRepository.findWithItemsById(orderId)
                .orElseThrow(() -> new BusinessException(ErrorCode.ORDER_NOT_FOUND));
    }

    // ------------------------------------------------------------------ mapping

    private OrderSummaryResponse toSummary(CustomerOrder order, String locale) {
        String thumbnail = order.getItems().isEmpty()
                ? null : order.getItems().get(0).getImageUrl();

        return new OrderSummaryResponse(
                order.getId(),
                order.getOrderNumber(),
                order.getFulfillmentStatus().name(),
                order.getPaymentStatus().name(),
                order.getPaymentMethod().name(),
                order.getGrandTotal(),
                order.getItems().size(),
                order.totalQuantity(),
                order.getContactName(),
                PhoneNormalizer.toLocalFormat(order.getContactPhone()),
                order.getShipGovernorateName(),
                thumbnail,
                order.getPlacedAt(),
                invoiceService.findInvoiceNumberForOrder(order.getId()));
    }

    private OrderResponse toResponse(CustomerOrder order, String locale) {
        return toResponse(order, locale, true);
    }

    /** {@code admin} adds the staff-only hint about cancelled invoices; customers never get it. */
    private OrderResponse toResponse(CustomerOrder order, String locale, boolean admin) {
        List<OrderItemResponse> items = order.getItems().stream()
                .map(item -> toItemResponse(item, locale))
                .toList();

        List<OrderResponse.TimelineEntry> timeline = historyRepository
                .findByOrderIdOrderByCreatedAtAsc(order.getId()).stream()
                .map(entry -> new OrderResponse.TimelineEntry(
                        entry.getStatusKind().name(),
                        entry.getFromStatus(),
                        entry.getToStatus(),
                        entry.getNote(),
                        entry.getCreatedAt()))
                .toList();

        OrderResponse.AddressSnapshot address = new OrderResponse.AddressSnapshot(
                order.getShipGovernorateName(),
                order.getShipCityName(),
                order.getShipArea(),
                order.getShipStreetAddress(),
                order.getShipBuilding(),
                order.getShipFloor(),
                order.getShipApartment(),
                order.getShipLandmark(),
                order.formattedAddress());

        return new OrderResponse(
                order.getId(),
                order.getOrderNumber(),
                order.getFulfillmentStatus().name(),
                order.getPaymentStatus().name(),
                order.getPaymentMethod().name(),
                order.getCurrency(),
                order.getSubtotalGross(),
                order.getDiscountTotal(),
                order.getShippingCost(),
                Boolean.TRUE.equals(order.getShippingCapApplied()),
                order.getShippingUncappedCost(),
                shippingBreakdownJson.fromJson(order.getShippingBreakdown()),
                order.getCodFee(),
                order.getAssemblyTotal(),
                order.getGrandTotal(),
                order.getTaxTotal(),
                order.getNetTotal(),
                order.getContactName(),
                PhoneNormalizer.toLocalFormat(order.getContactPhone()),
                PhoneNormalizer.toLocalFormat(order.getContactAltPhone()),
                order.getContactEmail(),
                address,
                order.getShippingZoneName(),
                order.getDeliveryDaysMin() == null ? null : (int) order.getDeliveryDaysMin(),
                order.getDeliveryDaysMax() == null ? null : (int) order.getDeliveryDaysMax(),
                order.getPreferredDeliveryDate(),
                order.getPreferredDeliverySlot(),
                order.getScheduledDeliveryAt(),
                order.getCustomerNote(),
                invoiceService.findInvoiceNumberForOrder(order.getId()),
                items,
                order.totalQuantity(),
                timeline,
                order.isCancellable(),
                order.getPlacedAt(),
                order.getConfirmedAt(),
                order.getShippedAt(),
                order.getDeliveredAt(),
                order.getCancelledAt(),
                order.getCancelReason(),
                admin && invoiceService.hasCancelledInvoices(order.getId()) ? Boolean.TRUE : null);
    }

    private OrderItemResponse toItemResponse(OrderItem item, String locale) {
        return new OrderItemResponse(
                item.getId(),
                item.getVariant() == null ? null : item.getVariant().getId(),
                item.getProduct() == null ? null : item.getProduct().getId(),
                item.getProduct() == null ? null : item.getProduct().getSlug(),
                // From the SNAPSHOT, never from the live product.
                item.nameFor(locale),
                item.getSku(),
                item.getVariantSummary(),
                item.getImageUrl(),
                item.getUnitPriceGross(),
                item.getQuantity(),
                item.getLineDiscount(),
                item.getAllocatedCartDiscount(),
                item.getLineTotalGross(),
                item.getLineTaxAmount(),
                item.getAssemblyFee(),
                item.assemblyTotal(),
                item.getQuantityReturned(),
                item.returnableQuantity(),
                item.getListPriceGross(),
                item.getPromotionName());
    }
}