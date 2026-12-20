package com.velora.api.shipping.service;

import com.velora.api.catalog.domain.ShippingSizeClass;
import com.velora.api.shipping.domain.ShippingRate;
import com.velora.api.shipping.domain.ShippingZone;
import java.math.BigDecimal;
import java.util.Collection;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * Every active rate of one zone — one per size class.
 *
 * <p>The COD fee is written identically to every row of a zone (see
 * {@code ShippingAdminService.saveRate}), so it is read from whichever row comes first.
 * Delivery days belong to each size: a small piece arrives sooner than a large one.
 */
public final class ZoneRates {

    private final ShippingZone zone;
    private final Map<ShippingSizeClass, ShippingRate> bySize = new EnumMap<>(ShippingSizeClass.class);
    private final ShippingRate any;

    /** @param rates not empty — callers decide what "no rates" means for them */
    public ZoneRates(List<ShippingRate> rates) {
        if (rates.isEmpty()) {
            throw new IllegalArgumentException("A zone needs at least one rate");
        }
        this.any = rates.get(0);
        this.zone = any.getZone();
        rates.forEach(r -> bySize.put(r.getSizeClass(), r));
    }

    public ShippingZone zone() {
        return zone;
    }

    public ShippingRate rateFor(ShippingSizeClass sizeClass) {
        return bySize.get(sizeClass);
    }

    public Map<ShippingSizeClass, ShippingRate> bySize() {
        return bySize;
    }

    /** Ceiling on the shipping total, or null when the zone has none. */
    public BigDecimal maxShippingCost() {
        return zone.getMaxShippingCost();
    }

    public BigDecimal codFee() {
        return any.getCodFee();
    }

    /** The quickest any size arrives in this zone: the start of the zone's overall range. */
    public short deliveryDaysMin() {
        return (short) bySize.values().stream().mapToInt(ShippingRate::getDeliveryDaysMin).min().orElse(0);
    }

    /** The slowest any size arrives in this zone: the end of the zone's overall range. */
    public short deliveryDaysMax() {
        return (short) bySize.values().stream().mapToInt(ShippingRate::getDeliveryDaysMax).max().orElse(0);
    }

    /**
     * When an order holding these sizes arrives. It comes in one delivery, so with its slowest
     * piece: the largest minimum and the largest maximum of its sizes. A size the zone has no
     * rate for is skipped (pricing refuses it anyway). With no sizes, the zone's overall range.
     */
    public DeliveryDays deliveryDaysFor(Collection<ShippingSizeClass> sizes) {
        List<ShippingRate> rows = sizes.stream().distinct().map(bySize::get).filter(Objects::nonNull).toList();
        if (rows.isEmpty()) {
            return new DeliveryDays(deliveryDaysMin(), deliveryDaysMax());
        }
        return new DeliveryDays(
                (short) rows.stream().mapToInt(ShippingRate::getDeliveryDaysMin).max().orElse(0),
                (short) rows.stream().mapToInt(ShippingRate::getDeliveryDaysMax).max().orElse(0));
    }

    /** A delivery estimate in days, from min to max. */
    public record DeliveryDays(short min, short max) {
    }
}
