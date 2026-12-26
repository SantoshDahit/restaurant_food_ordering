package com.restaurant.api;

import com.fasterxml.jackson.databind.JsonNode;
import com.restaurant.api.entity.MenuItem;
import com.restaurant.api.gateway.esewa.EsewaClient.StatusResult;
import com.restaurant.api.gateway.esewa.EsewaSignatureUtil;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.http.HttpMethod;

import java.math.BigDecimal;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

class PaymentSecurityTest extends IntegrationTestBase {
    private static final String SECRET = "restaurant-a-secret";
    private static final String FULL_FIELDS = "transaction_code,status,total_amount,transaction_uuid,product_code,signed_field_names";

    private String restaurant;
    private MenuItem item;
    private String order;
    private BigDecimal total;

    @BeforeEach
    void placeKioskOrder() throws Exception {
        restaurant = restaurantOf(OWNER_A).getCode();
        item = menuItemOf(restaurant);
        order = createOrder(restaurant, "KIOSK");
        addItem(null, order, item.getCode(), 2).andExpect(status().isOk());
        total = item.getPrice().multiply(BigDecimal.valueOf(2));
        call(HttpMethod.PATCH, "/v1/restaurants/" + restaurant + "/esewa-credentials", OWNER_A,
                Map.of("productCode", "SHOP_A", "secretKey", SECRET, "enabled", true)).andExpect(status().isOk());
    }

    private Map<String, Object> payment(String method, Object amount) {
        Map<String, Object> body = new LinkedHashMap<>(Map.of(
                "restaurantCode", restaurant, "orderCode", order, "paymentMethod", method));
        if (amount != null) body.put("amount", amount);
        return body;
    }

    private JsonNode kitchen() throws Exception {
        return json(call(HttpMethod.GET, "/v1/orders/kitchen?restaurantCode=" + restaurant, OWNER_A, null)
                .andExpect(status().isOk()));
    }

    private JsonNode startEsewa(String claimedRestaurant) throws Exception {
        return json(call(HttpMethod.POST, "/v1/payments/esewa/initiate", null, Map.of(
                "restaurantCode", claimedRestaurant, "orderCode", order, "amount", 1,
                "successUrl", "https://x.test", "failureUrl", "https://x.test")).andExpect(status().isOk()));
    }

    private String callback(JsonNode fields, String signedFields, String signature) throws Exception {
        Map<String, String> data = new LinkedHashMap<>();
        data.put("transaction_code", "TX1");
        data.put("status", "COMPLETE");
        data.put("total_amount", fields.path("total_amount").asText());
        data.put("transaction_uuid", fields.path("transaction_uuid").asText());
        data.put("product_code", fields.path("product_code").asText());
        data.put("signed_field_names", signedFields);
        if (signature == null) {
            StringBuilder message = new StringBuilder();
            for (String name : signedFields.split(",")) {
                message.append(message.isEmpty() ? "" : ",").append(name).append("=").append(data.get(name));
            }
            signature = EsewaSignatureUtil.sign(SECRET, message.toString());
        }
        data.put("signature", signature);
        return Base64.getEncoder().encodeToString(objectMapper.writeValueAsBytes(data));
    }

    @ParameterizedTest
    @ValueSource(strings = {"FONEPAY", "KHALTI", "ESEWA"})
    void customerCannotDeclareADigitalPayment(String method) throws Exception {
        call(HttpMethod.POST, "/v1/payments", null, payment(method, total)).andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errorCode").value("PAYMENT_METHOD_NOT_ALLOWED"));
        call(HttpMethod.POST, "/v1/payments", OWNER_B, payment(method, total)).andExpect(status().isBadRequest());
        assertThat(kitchen()).isEmpty();
    }

    @Test
    void customerAmountIsIgnoredAndCashReachesKitchenOnlyWhenConfirmed() throws Exception {
        JsonNode cash = json(call(HttpMethod.POST, "/v1/payments", null, payment("CASH", 1)).andExpect(status().isOk()));
        assertThat(cash.path("amount").decimalValue()).isEqualByComparingTo(total);
        assertThat(cash.path("status").asText()).isEqualTo("PENDING");
        assertThat(kitchen()).isEmpty();

        String statusPath = "/v1/payments/" + cash.path("code").asText() + "/status";
        call(HttpMethod.PATCH, statusPath, OWNER_B, Map.of("status", "COMPLETED")).andExpect(status().isForbidden());
        call(HttpMethod.PATCH, statusPath, OWNER_A, Map.of("status", "COMPLETED")).andExpect(status().isOk());
        assertThat(kitchen()).hasSize(1);

        addItem(null, order, item.getCode(), 5).andExpect(status().isConflict());
        call(HttpMethod.POST, "/v1/payments", null, payment("CASH", null)).andExpect(status().isConflict());
    }

    @Test
    void staffPartPaymentDoesNotReleaseThePrepaidOrder() throws Exception {
        call(HttpMethod.POST, "/v1/payments", OWNER_A, payment("KHALTI", total.add(BigDecimal.ONE)))
                .andExpect(status().isBadRequest());
        call(HttpMethod.POST, "/v1/payments", OWNER_A, payment("KHALTI", BigDecimal.ONE))
                .andExpect(status().isOk()).andExpect(jsonPath("$.status").value("COMPLETED"));
        assertThat(kitchen()).isEmpty();
        call(HttpMethod.POST, "/v1/payments", OWNER_A, payment("KHALTI", null)).andExpect(status().isOk());
        assertThat(kitchen()).hasSize(1);
    }

    @Test
    void customerCannotSetADiscountOrOrderAnotherRestaurantsItem() throws Exception {
        Map<String, Object> discounted = Map.of("menuItemCode", item.getCode(), "quantity", 1, "discountAmount", 10, "notes", "n");
        String path = "/v1/orders/" + order + "/items";
        call(HttpMethod.POST, path, null, discounted).andExpect(status().isForbidden());
        call(HttpMethod.POST, path, OWNER_B, discounted).andExpect(status().isForbidden());
        call(HttpMethod.POST, path, OWNER_A, discounted).andExpect(status().isOk());
        call(HttpMethod.POST, path, OWNER_A, Map.of("menuItemCode", item.getCode(), "quantity", 1,
                "discountAmount", 99999, "notes", "m")).andExpect(status().isBadRequest());
        addItem(null, order, menuItemOf(restaurantOf(OWNER_B).getCode()).getCode(), 1).andExpect(status().isNotFound());
    }

    @Test
    void esewaChargesTheOrderTotalToTheOrdersRestaurant() throws Exception {
        JsonNode fields = startEsewa(restaurantOf(OWNER_B).getCode()).path("fields");
        assertThat(new BigDecimal(fields.path("total_amount").asText())).isEqualByComparingTo(total);
        assertThat(fields.path("product_code").asText()).isEqualTo("SHOP_A");
        // The amount is fixed now, so the bill must not grow behind it.
        addItem(null, order, item.getCode(), 1).andExpect(status().isConflict())
                .andExpect(jsonPath("$.errorCode").value("PAYMENT_IN_PROGRESS"));
    }

    @Test
    void replayedInitiateSignatureCannotForgeSuccessWhenEsewaIsDown() throws Exception {
        when(esewaClient.checkStatus(any(), any(), any())).thenReturn(StatusResult.UNAVAILABLE);
        JsonNode fields = startEsewa(restaurant).path("fields");
        String forged = callback(fields, "total_amount,transaction_uuid,product_code", fields.path("signature").asText());
        call(HttpMethod.POST, "/v1/payments/esewa/verify", null, Map.of("data", forged)).andExpect(status().isBadRequest());
        assertThat(kitchen()).isEmpty();
    }

    @Test
    void genuineEsewaCallbackCompletesThePayment() throws Exception {
        when(esewaClient.checkStatus(any(), any(), any())).thenReturn(StatusResult.COMPLETE);
        String data = callback(startEsewa(restaurant).path("fields"), FULL_FIELDS, null);
        call(HttpMethod.POST, "/v1/payments/esewa/verify", null, Map.of("data", data))
                .andExpect(status().isOk()).andExpect(jsonPath("$.status").value("COMPLETED"));
        assertThat(kitchen()).hasSize(1);
    }
}
