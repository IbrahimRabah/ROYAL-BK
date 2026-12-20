package com.velora.api.shipping;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.velora.api.catalog.domain.ShippingSizeClass;
import com.velora.api.shipping.domain.ShippingRate;
import com.velora.api.shipping.dto.DeliveryOptionResponse;
import com.velora.api.shipping.dto.ShippingRateRequest;
import com.velora.api.shipping.service.ShippingAdminService;
import com.velora.api.shipping.service.ShippingService;
import com.velora.api.shipping.service.ZoneRates;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;

/**
 * GET /shipping/governorates: per-governorate fee and delivery days with no cart, against the
 * rates V12 seeds. Read-only.
 */
@SpringBootTest
class DeliveryOptionsIntegrationTest {

    @Autowired private WebApplicationContext context;
    @Autowired private ShippingService shippingService;
    @Autowired private ShippingAdminService shippingAdminService;

    private MockMvc mvc;

    @BeforeEach
    void setUp() {
        mvc = MockMvcBuilders.webAppContextSetup(context)
                .apply(SecurityMockMvcConfigurers.springSecurity()).build();
    }

    @Test
    @DisplayName("Public: no token needed, with or without sizeClass; an unknown size is a 400")
    void isPublic() throws Exception {
        mvc.perform(get("/api/v1/shipping/governorates")).andExpect(status().isOk());
        mvc.perform(get("/api/v1/shipping/governorates").param("sizeClass", "LARGE"))
                .andExpect(status().isOk());
        mvc.perform(get("/api/v1/shipping/governorates").param("sizeClass", "HUGE"))
                .andExpect(status().isBadRequest());
    }

    @Test
    @DisplayName("Cost is the zone's per-unit fee for the size; free is exactly cost == 0")
    void costAndFreeFlag() {
        List<DeliveryOptionResponse> large = shippingService.listDeliveryOptions(ShippingSizeClass.LARGE, "en");

        DeliveryOptionResponse cairo = byCode(large, "CAI");
        assertThat(cairo.shippingCost()).isEqualByComparingTo("0.00");
        assertThat(cairo.free()).isTrue();

        DeliveryOptionResponse asyut = byCode(large, "AST");
        assertThat(asyut.shippingCost()).isEqualByComparingTo("550.00");
        assertThat(asyut.free()).isFalse();
        assertThat(asyut.sizeClass()).isEqualTo(ShippingSizeClass.LARGE);
        assertThat(asyut.deliveryDaysMin()).isLessThanOrEqualTo(asyut.deliveryDaysMax());

        for (DeliveryOptionResponse option : large) {
            assertThat(option.free()).as(option.code()).isEqualTo(option.shippingCost().signum() == 0);
        }
    }

    @Test
    @DisplayName("Without sizeClass the cost is the cheapest size; names follow the locale")
    void defaultsToCheapestSizeAndLocalises() {
        DeliveryOptionResponse delta = byCode(shippingService.listDeliveryOptions(null, "en"), "DAK");
        assertThat(delta.sizeClass()).isNull();
        assertThat(delta.shippingCost()).isEqualByComparingTo("100.00");

        assertThat(byCode(shippingService.listDeliveryOptions(null, "en"), "CAI").name()).isEqualTo("Cairo");
        assertThat(byCode(shippingService.listDeliveryOptions(null, "ar"), "CAI").name())
                .isNotEqualTo("Cairo");
    }

    @Test
    @DisplayName("Governorates in no zone are omitted, as GOVERNORATE_NOT_SERVED treats them")
    void closedGovernoratesAreOmitted() {
        List<DeliveryOptionResponse> all = shippingService.listDeliveryOptions(null, "en");
        assertThat(all).extracting(DeliveryOptionResponse::code)
                .doesNotContain("SSI", "ASW", "LUX").contains("CAI", "ALX");
    }

    @Test
    @DisplayName("Delivery days belong to the size: the product page shows its size's, a cart its slowest piece's")
    void deliveryDaysPerSize() {
        Long dakahlia = byCode(shippingService.listDeliveryOptions(null, "en"), "DAK").id();
        ZoneRates before = shippingService.requireRatesFor(dakahlia);
        ShippingRate small = before.rateFor(ShippingSizeClass.SMALL);
        ShippingRate large = before.rateFor(ShippingSizeClass.LARGE);
        Long zoneId = before.zone().getId();
        try {
            shippingAdminService.saveRate(new ShippingRateRequest(zoneId, ShippingSizeClass.SMALL,
                    small.getBaseCost(), null, 1, 3), null);
            shippingAdminService.saveRate(new ShippingRateRequest(zoneId, ShippingSizeClass.LARGE,
                    large.getBaseCost(), null, 7, 10), null);

            DeliveryOptionResponse forSmall = byCode(
                    shippingService.listDeliveryOptions(ShippingSizeClass.SMALL, "en"), "DAK");
            assertThat(forSmall.deliveryDaysMin()).isEqualTo(1);
            assertThat(forSmall.deliveryDaysMax()).isEqualTo(3);
            DeliveryOptionResponse forLarge = byCode(
                    shippingService.listDeliveryOptions(ShippingSizeClass.LARGE, "en"), "DAK");
            assertThat(forLarge.deliveryDaysMin()).isEqualTo(7);
            assertThat(forLarge.deliveryDaysMax()).isEqualTo(10);
            assertThat(forLarge.shippingRates()).anySatisfy(r -> {
                assertThat(r.sizeClass()).isEqualTo(ShippingSizeClass.SMALL);
                assertThat(r.deliveryDaysMax()).isEqualTo(3);
            });

            DeliveryOptionResponse anySize = byCode(shippingService.listDeliveryOptions(null, "en"), "DAK");
            assertThat(anySize.deliveryDaysMin()).as("the zone's whole range").isEqualTo(1);
            assertThat(anySize.deliveryDaysMax()).isEqualTo(10);

            ZoneRates rates = shippingService.requireRatesFor(dakahlia);
            ZoneRates.DeliveryDays cart = rates.deliveryDaysFor(
                    List.of(ShippingSizeClass.SMALL, ShippingSizeClass.LARGE, ShippingSizeClass.SMALL));
            assertThat(cart.min()).as("a cart arrives with its slowest piece").isEqualTo((short) 7);
            assertThat(cart.max()).isEqualTo((short) 10);
            assertThat(rates.deliveryDaysFor(List.of(ShippingSizeClass.SMALL)).max()).isEqualTo((short) 3);
        } finally {
            shippingAdminService.saveRate(new ShippingRateRequest(zoneId, ShippingSizeClass.SMALL,
                    small.getBaseCost(), null, (int) small.getDeliveryDaysMin(), (int) small.getDeliveryDaysMax()), null);
            shippingAdminService.saveRate(new ShippingRateRequest(zoneId, ShippingSizeClass.LARGE,
                    large.getBaseCost(), null, (int) large.getDeliveryDaysMin(), (int) large.getDeliveryDaysMax()), null);
        }
    }

    private static DeliveryOptionResponse byCode(List<DeliveryOptionResponse> list, String code) {
        return list.stream().filter(o -> o.code().equals(code)).findFirst().orElseThrow();
    }
}
