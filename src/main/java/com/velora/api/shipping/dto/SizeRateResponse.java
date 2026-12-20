package com.velora.api.shipping.dto;

import com.velora.api.catalog.domain.ShippingSizeClass;
import com.velora.api.common.util.MoneyUtils;
import com.velora.api.shipping.domain.ShippingRate;
import io.swagger.v3.oas.annotations.media.Schema;
import java.math.BigDecimal;

@Schema(description = "What one unit of a size class costs to ship to a zone, and how long it takes")
public record SizeRateResponse(
        ShippingSizeClass sizeClass,
        @Schema(example = "150.00") BigDecimal unitCost,
        @Schema(example = "3") int deliveryDaysMin,
        @Schema(example = "7") int deliveryDaysMax
) {

    public static SizeRateResponse of(ShippingRate rate) {
        return new SizeRateResponse(rate.getSizeClass(), MoneyUtils.round(rate.getBaseCost()),
                rate.getDeliveryDaysMin(), rate.getDeliveryDaysMax());
    }
}
