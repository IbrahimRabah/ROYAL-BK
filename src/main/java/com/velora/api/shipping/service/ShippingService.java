package com.velora.api.shipping.service;

import com.velora.api.cart.domain.Cart;
import com.velora.api.cart.domain.CartItem;
import com.velora.api.cart.domain.CartStatus;
import com.velora.api.cart.repository.CartRepository;
import com.velora.api.cart.security.GuestTokenService;
import com.velora.api.common.exception.BusinessException;
import com.velora.api.common.exception.ErrorCode;
import com.velora.api.common.util.MoneyUtils;
import com.velora.api.shipping.domain.Governorate;
import com.velora.api.shipping.domain.ShippingRate;
import com.velora.api.catalog.domain.ShippingSizeClass;
import com.velora.api.shipping.dto.DeliveryOptionResponse;
import com.velora.api.shipping.dto.ShippingBreakdownLine;
import com.velora.api.shipping.dto.GovernorateResponse;
import com.velora.api.shipping.dto.ShippingQuoteResponse;
import com.velora.api.shipping.dto.SizeRateResponse;
import com.velora.api.shipping.repository.GovernorateRepository;
import com.velora.api.shipping.repository.ShippingRateRepository;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Shipping quotes and the governorate list.
 *
 * <p>Everything is driven by the governorate. Postal codes are not usable in this
 * market, so the governorate is both what the customer picks and what determines
 * the price.
 */
@Service
@Transactional(readOnly = true)
public class ShippingService {

    private static final Logger log = LoggerFactory.getLogger(ShippingService.class);

    private final GovernorateRepository governorateRepository;
    private final ShippingRateRepository rateRepository;
    private final CartRepository cartRepository;
    private final ShippingCalculator calculator;
    private final GuestTokenService guestTokenService;

    public ShippingService(GovernorateRepository governorateRepository,
                           ShippingRateRepository rateRepository,
                           CartRepository cartRepository,
                           ShippingCalculator calculator,
                           GuestTokenService guestTokenService) {
        this.governorateRepository = governorateRepository;
        this.rateRepository = rateRepository;
        this.cartRepository = cartRepository;
        this.calculator = calculator;
        this.guestTokenService = guestTokenService;
    }

    /**
     * All governorates with their rate, for the address form and the shipping
     * estimator.
     *
     * <p>A governorate with no configured rate is returned with {@code served =
     * false} rather than hidden — the customer should see their governorate and be
     * told we do not deliver there, not silently fail to find it in the list.
     */
    public List<GovernorateResponse> listGovernorates(String locale) {
        List<Governorate> governorates =
                governorateRepository.findByActiveTrueOrderByDisplayOrderAsc();

        List<GovernorateResponse> result = new ArrayList<>();
        for (Governorate governorate : governorates) {
            List<ShippingRate> found = rateRepository.findAllForGovernorate(governorate.getId());
            if (found.isEmpty()) {
                result.add(new GovernorateResponse(governorate.getId(), governorate.getCode(),
                        governorate.nameFor(locale), null, List.of(), null, null, null, false));
                continue;
            }

            ZoneRates rates = new ZoneRates(found);
            List<SizeRateResponse> sizeRates = found.stream()
                    .map(SizeRateResponse::of)
                    .toList();

            result.add(new GovernorateResponse(
                    governorate.getId(),
                    governorate.getCode(),
                    governorate.nameFor(locale),
                    rates.zone().nameFor(locale),
                    sizeRates,
                    rates.maxShippingCost(),
                    (int) rates.deliveryDaysMin(),
                    (int) rates.deliveryDaysMax(),
                    true));
        }
        return result;
    }

    /**
     * Delivery cost and estimate per SERVED governorate, with no cart — for the product page.
     * Closed governorates (no zone, or a zone without rates) are omitted; the address form's
     * {@link #listGovernorates} is the list that keeps them as {@code served: false}.
     *
     * <p>The cost is the zone's per-unit fee for {@code sizeClass} (or the cheapest size when it is
     * null), capped at the zone's maximum. It does NOT include the COD fee, assembly, or the
     * quantity multiplier; weight and the old free-shipping threshold are not used anywhere.
     * Free means exactly "that cost is 0". Two queries in total, whatever the governorate count.
     */
    public List<DeliveryOptionResponse> listDeliveryOptions(ShippingSizeClass sizeClass,
                                                            String locale) {
        Map<Long, List<ShippingRate>> ratesByGovernorate = new HashMap<>();
        for (Object[] row : rateRepository.findAllWithGovernorateId()) {
            ratesByGovernorate.computeIfAbsent(((Number) row[0]).longValue(), k -> new ArrayList<>())
                    .add((ShippingRate) row[1]);
        }

        List<DeliveryOptionResponse> result = new ArrayList<>();
        for (Governorate governorate : governorateRepository.findByActiveTrueOrderByDisplayOrderAsc()) {
            List<ShippingRate> found = ratesByGovernorate.get(governorate.getId());
            if (found == null || found.isEmpty()) {
                continue;
            }
            ZoneRates rates = new ZoneRates(found);
            BigDecimal cap = rates.maxShippingCost();

            BigDecimal unit;
            if (sizeClass != null) {
                ShippingRate rate = rates.rateFor(sizeClass);
                unit = rate == null ? null : MoneyUtils.round(rate.getBaseCost());
            } else {
                unit = found.stream().map(r -> MoneyUtils.round(r.getBaseCost()))
                        .min(BigDecimal::compareTo).orElse(null);
            }
            BigDecimal cost = unit == null ? null
                    : (cap != null && unit.compareTo(cap) > 0 ? MoneyUtils.round(cap) : unit);
            // The days of this product's size; with no size, the zone's whole range.
            ZoneRates.DeliveryDays days = rates.deliveryDaysFor(
                    sizeClass == null ? List.of() : List.of(sizeClass));

            result.add(new DeliveryOptionResponse(
                    governorate.getId(),
                    governorate.getCode(),
                    governorate.nameFor(locale),
                    rates.zone().nameFor(locale),
                    sizeClass,
                    cost,
                    cost != null && cost.signum() == 0,
                    found.stream()
                            .map(SizeRateResponse::of)
                            .toList(),
                    cap == null ? null : MoneyUtils.round(cap),
                    days.min(),
                    days.max()));
        }
        return result;
    }

    /**
     * What delivery will cost for this cart to this governorate.
     *
     * <p>Called from the cart page estimator and again at checkout. Cheap enough to
     * call on every governorate change.
     */
    public ShippingQuoteResponse quote(Long governorateId, Long userId, String guestToken,
                                       Long explicitCartId, boolean codApplies,
                                       String locale) {

        Governorate governorate = governorateRepository.findById(governorateId)
                .orElseThrow(() -> new BusinessException(ErrorCode.RESOURCE_NOT_FOUND,
                        "Governorate not found"));

        List<ShippingRate> found = rateRepository.findAllForGovernorate(governorateId);
        if (found.isEmpty()) {
            log.warn("No shipping rate configured for governorate {} ({})",
                    governorateId, governorate.getCode());
            throw new BusinessException(ErrorCode.GOVERNORATE_NOT_SERVED,
                    "We do not deliver to %s yet".formatted(governorate.nameFor(locale)));
        }
        ZoneRates rates = new ZoneRates(found);

        Cart cart = resolveCart(userId, guestToken, explicitCartId);
        BigDecimal subtotal = subtotalOf(cart);
        int weight = weightOf(cart);

        var calculation = calculator.calculate(rates, shippingLinesOf(cart), codApplies);
        BigDecimal assembly = assemblyOf(cart);
        // The cart arrives with its slowest piece.
        ZoneRates.DeliveryDays days = rates.deliveryDaysFor(calculation.breakdown().stream()
                .map(ShippingBreakdownLine::sizeClass).toList());

        return new ShippingQuoteResponse(
                governorate.getId(),
                governorate.nameFor(locale),
                rates.zone().nameFor(locale),
                calculation.shippingCost(),
                calculation.capApplied(),
                calculation.uncappedCost(),
                calculation.breakdown(),
                calculation.codFee(),
                assembly,
                calculation.freeShippingApplied(),
                null,
                null,
                days.min(),
                days.max(),
                subtotal,
                weight,
                MoneyUtils.round(subtotal.add(assembly).add(calculation.totalDeliveryCharge())));
    }

    /**
     * Whether we deliver to a governorate right now: it is in an active zone that has rates.
     * The same test the quote, checkout and address form apply.
     */
    public boolean isServed(Long governorateId) {
        return !rateRepository.findAllForGovernorate(governorateId).isEmpty();
    }

    /**
     * The rate for an order being created. Throws rather than returning empty,
     * because an order cannot be priced without it.
     */
    public ZoneRates requireRatesFor(Long governorateId) {
        List<ShippingRate> found = rateRepository.findAllForGovernorate(governorateId);
        if (found.isEmpty()) {
            // A governorate in no zone (or in a zone with no rates) is simply one we do
            // not deliver to — the same answer the quote and the address form give.
            // A zone that has rates but lacks one SIZE is a different problem, and
            // ShippingCalculator reports that as SHIPPING_RATE_NOT_CONFIGURED.
            throw new BusinessException(ErrorCode.GOVERNORATE_NOT_SERVED);
        }
        return new ZoneRates(found);
    }

    // ------------------------------------------------------------------ internal

    private Cart resolveCart(Long userId, String guestToken, Long explicitCartId) {
        if (explicitCartId != null) {
            // Cart ids are sequential integers, so an id alone proves nothing. The cart must
            // be the caller's own; a cart that is someone else's gets exactly the response a
            // cart that does not exist gets (404), so ids cannot be probed.
            Cart cart = cartRepository.findByIdAndStatus(explicitCartId, CartStatus.ACTIVE)
                    .orElseThrow(ShippingService::cartNotFound);
            if (!ownedBy(cart, userId, guestToken)) {
                throw cartNotFound();
            }
            return cart;
        }
        if (userId != null) {
            return cartRepository.findByUserIdAndStatus(userId, CartStatus.ACTIVE)
                    .orElseThrow(() -> new BusinessException(ErrorCode.CART_EMPTY));
        }
        if (guestToken != null && !guestToken.isBlank()) {
            // Resolves a cart straight from the guest token, the same as
            // CartService.findOrCreate() — same verification for the same reason: a
            // quote leaks cart subtotal and weight to anyone holding the token.
            guestTokenService.verify(guestToken);
            return cartRepository.findByGuestTokenAndStatus(guestToken, CartStatus.ACTIVE)
                    .orElseThrow(() -> new BusinessException(ErrorCode.CART_EMPTY));
        }
        throw new BusinessException(ErrorCode.CART_EMPTY,
                "Sign in, or send an X-Guest-Token header");
    }

    private static BusinessException cartNotFound() {
        return new BusinessException(ErrorCode.RESOURCE_NOT_FOUND, "Cart not found");
    }

    /**
     * Signed in: the cart belongs to that user. Anonymous: the cart carries the guest token the
     * caller presented, which must also carry a valid signature.
     */
    private boolean ownedBy(Cart cart, Long userId, String guestToken) {
        if (userId != null) {
            return cart.getUser() != null && userId.equals(cart.getUser().getId());
        }
        if (guestToken == null || guestToken.isBlank() || cart.getGuestToken() == null) {
            return false;
        }
        guestTokenService.verify(guestToken);
        return guestToken.equals(cart.getGuestToken());
    }

    /** Each cart line's product size class and quantity — what shipping is priced from. */
    private List<ShippingCalculator.Line> shippingLinesOf(Cart cart) {
        List<ShippingCalculator.Line> lines = new ArrayList<>();
        for (CartItem item : cart.getItems()) {
            lines.add(new ShippingCalculator.Line(
                    item.getVariant().getProduct().getShippingSizeClass(),
                    item.getQuantity(),
                    item.getVariant().getSku()));
        }
        return lines;
    }

    /** Per-piece assembly fee x quantity over the whole cart — the same rule checkout applies. */
    private BigDecimal assemblyOf(Cart cart) {
        BigDecimal total = MoneyUtils.ZERO;
        for (CartItem item : cart.getItems()) {
            total = total.add(MoneyUtils.lineTotal(
                    item.getVariant().getProduct().effectiveAssemblyFee(), item.getQuantity()));
        }
        return MoneyUtils.round(total);
    }

    /** Priced from the CURRENT variant price, exactly like the cart does. */
    private BigDecimal subtotalOf(Cart cart) {
        BigDecimal subtotal = MoneyUtils.ZERO;
        for (CartItem item : cart.getItems()) {
            subtotal = subtotal.add(
                    MoneyUtils.lineTotal(item.getVariant().getPrice(), item.getQuantity()));
        }
        return MoneyUtils.round(subtotal);
    }

    /**
     * Total weight, from the variants. This is why {@code weightGrams} sits on the
     * variant and not the product: a 42 mm steel watch and a 38 mm one do not weigh
     * the same, and the courier bills the difference.
     */
    private int weightOf(Cart cart) {
        int total = 0;
        for (CartItem item : cart.getItems()) {
            total += item.getVariant().getWeightGrams() * item.getQuantity();
        }
        return total;
    }
}
