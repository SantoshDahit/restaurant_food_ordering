package com.restaurant.api;

import com.restaurant.api.entity.RestaurantTable;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.http.HttpMethod;

import java.util.Map;

import static org.springframework.http.HttpMethod.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

class TenantIsolationTest extends IntegrationTestBase {

    private void onlyOwnerAndAdmin(HttpMethod method, String path, Object body) throws Exception {
        call(method, path, null, body).andExpect(status().isUnauthorized());
        call(method, path, OWNER_B, body).andExpect(status().isForbidden());
        call(method, path, STAFF, body).andExpect(status().isForbidden());
        call(method, path, ADMIN, body).andExpect(status().is2xxSuccessful());
        call(method, path, OWNER_A, body).andExpect(status().is2xxSuccessful());
    }

    @ParameterizedTest
    @ValueSource(strings = {"/v1/orders/search?", "/v1/orders/kitchen?", "/v1/payments/search?", "/v1/tables/search?",
            "/v1/employees/search?", "/v1/attendance/search?", "/v1/payroll/search?",
            "/v1/analytics/revenue?from=2026-01-01&to=2026-01-02&", "/v1/analytics/top-items?from=2026-01-01&to=2026-01-02&"})
    void listsAreScopedToTheOwnersRestaurant(String path) throws Exception {
        onlyOwnerAndAdmin(GET, path + "restaurantCode=" + restaurantOf(OWNER_A).getCode(), null);
    }

    @ParameterizedTest
    @ValueSource(strings = {"orders", "payments", "tables", "employees", "attendance", "payroll"})
    void unscopedSearchIsRefused(String resource) throws Exception {
        call(GET, "/v1/" + resource + "/search", OWNER_A, null).andExpect(status().is4xxClientError());
    }

    @Test
    void restaurantSettingsBelongToTheOwner() throws Exception {
        String path = "/v1/restaurants/" + restaurantOf(OWNER_A).getCode();
        onlyOwnerAndAdmin(GET, path, null);
        onlyOwnerAndAdmin(PATCH, path, Map.of("phone", "01-1"));
        onlyOwnerAndAdmin(PATCH, path + "/esewa-credentials", Map.of("productCode", "P", "secretKey", "S", "enabled", true));
        onlyOwnerAndAdmin(PATCH, path + "/fonepay-credentials",
                Map.of("merchantCode", "M", "username", "U", "password", "P", "secretKey", "S", "enabled", true));
        call(DELETE, path, OWNER_B, null).andExpect(status().isForbidden());
        onlyOwnerAndAdmin(GET, "/v1/restaurants/by-owner/" + user(OWNER_A).getCode(), null);
        call(POST, "/v1/restaurants", OWNER_B, Map.of("name", "X", "address", "X", "businessNumber", "X",
                "userCode", user(STAFF).getCode())).andExpect(status().isForbidden());
    }

    @Test
    void menuAndTablesCannotBeChangedByAnotherOwner() throws Exception {
        String a = restaurantOf(OWNER_A).getCode();
        var item = menuItemOf(a);
        onlyOwnerAndAdmin(PATCH, "/v1/menu-items/" + item.getCode(), Map.of("price", 5));
        onlyOwnerAndAdmin(PATCH, "/v1/menu-categories/" + item.getCategoryCode(), Map.of("name", "N"));
        onlyOwnerAndAdmin(POST, "/v1/menu-items", Map.of("restaurantCode", a, "name", "N", "price", 5));
        onlyOwnerAndAdmin(POST, "/v1/menu-categories", Map.of("restaurantCode", a, "name", "N2", "categoryType", "DRINKS"));
        call(DELETE, "/v1/menu-items/" + item.getCode(), OWNER_B, null).andExpect(status().isForbidden());
        call(DELETE, "/v1/menu-categories/" + item.getCategoryCode(), OWNER_B, null).andExpect(status().isForbidden());
        // Own item, but filed under someone else's category.
        call(PATCH, "/v1/menu-items/" + menuItemOf(restaurantOf(OWNER_B).getCode()).getCode(), OWNER_B,
                Map.of("categoryCode", item.getCategoryCode())).andExpect(status().isNotFound());

        String table = "/v1/tables/" + tableOf(a).getCode();
        onlyOwnerAndAdmin(GET, table, null);
        onlyOwnerAndAdmin(PATCH, table, Map.of("capacity", 3));
        onlyOwnerAndAdmin(POST, table + "/qr", null);
        call(DELETE, table, OWNER_B, null).andExpect(status().isForbidden());
        call(POST, "/v1/tables", OWNER_B, Map.of("restaurantCode", a, "tableNumber", "Z9")).andExpect(status().isForbidden());
    }

    @Test
    void ordersCannotBeChangedByAnotherOwner() throws Exception {
        String a = restaurantOf(OWNER_A).getCode();
        String order = createOrder(a, "TAKEAWAY");
        String other = createOrder(a, "TAKEAWAY");
        String item = json(addItem(null, order, menuItemOf(a).getCode(), 1)).path("code").asText();
        onlyOwnerAndAdmin(PATCH, "/v1/orders/" + order + "/status", Map.of("status", "PREPARING"));
        onlyOwnerAndAdmin(PATCH, "/v1/orders/" + order + "/items/" + item, Map.of("quantity", 2));
        call(PATCH, "/v1/orders/" + order + "/items/" + item, OWNER_A, Map.of("quantity", -1)).andExpect(status().isBadRequest());
        call(DELETE, "/v1/orders/" + other + "/items/" + item, OWNER_A, null).andExpect(status().isNotFound());
        call(DELETE, "/v1/orders/" + order + "/items/" + item, OWNER_B, null).andExpect(status().isForbidden());
        call(DELETE, "/v1/orders/" + order, OWNER_B, null).andExpect(status().isForbidden());
        call(DELETE, "/v1/orders/" + order, OWNER_A, null).andExpect(status().isNoContent());
        // A table from restaurant A cannot be used for an order at B.
        call(POST, "/v1/orders", null, Map.of("restaurantCode", restaurantOf(OWNER_B).getCode(),
                "tableCode", tableOf(a).getCode(), "orderType", "QR_ORDER")).andExpect(status().isNotFound());
    }

    @Test
    void staffRecordsAreIsolated() throws Exception {
        String a = restaurantOf(OWNER_A).getCode();
        String b = restaurantOf(OWNER_B).getCode();
        Map<String, Object> person = Map.of("restaurantCode", a, "fullName", "E", "joinDate", "2026-01-01", "baseSalary", 10);
        call(POST, "/v1/employees", OWNER_B, person).andExpect(status().isForbidden());
        String employee = json(call(POST, "/v1/employees", OWNER_A, person).andExpect(status().isOk())).path("code").asText();
        onlyOwnerAndAdmin(GET, "/v1/employees/" + employee, null);
        onlyOwnerAndAdmin(PATCH, "/v1/employees/" + employee, Map.of("phone", "1"));

        String attendance = json(call(POST, "/v1/attendance", OWNER_A, Map.of("restaurantCode", a, "employeeCode", employee,
                "attendanceDate", "2026-01-02")).andExpect(status().isOk())).path("code").asText();
        onlyOwnerAndAdmin(PATCH, "/v1/attendance/" + attendance, Map.of("notes", "n"));
        String payroll = json(call(POST, "/v1/payroll", OWNER_A, Map.of("restaurantCode", a, "employeeCode", employee,
                "payPeriodStart", "2026-01-01", "payPeriodEnd", "2026-01-31", "netSalary", 10)).andExpect(status().isOk())).path("code").asText();
        onlyOwnerAndAdmin(GET, "/v1/payroll/" + payroll, null);
        onlyOwnerAndAdmin(PATCH, "/v1/payroll/" + payroll + "/status", Map.of("status", "PAID"));

        call(POST, "/v1/attendance", OWNER_B, Map.of("restaurantCode", b, "employeeCode", employee,
                "attendanceDate", "2026-01-03")).andExpect(status().isNotFound());
        call(DELETE, "/v1/employees/" + employee, OWNER_B, null).andExpect(status().isForbidden());
    }

    @Test
    void platformDirectoriesAreAdminOnly() throws Exception {
        for (String path : new String[]{"/v1/users/search", "/v1/restaurants/search", "/v1/admin/stats"}) {
            call(GET, path, OWNER_A, null).andExpect(status().isForbidden());
            call(GET, path, ADMIN, null).andExpect(status().isOk());
        }
        onlyOwnerAndAdmin(GET, "/v1/users/" + user(OWNER_A).getCode(), null);
    }

    @Test
    void customerPagesStayPublic() throws Exception {
        var restaurant = restaurantOf(OWNER_A);
        call(GET, "/v1/restaurants/by-kiosk-code/" + restaurant.getKioskCode(), null, null).andExpect(status().isOk());
        call(GET, "/v1/menu-items/search?restaurantCode=" + restaurant.getCode(), null, null).andExpect(status().isOk());
        call(GET, "/v1/menu-categories/search?restaurantCode=" + restaurant.getCode(), null, null).andExpect(status().isOk());
        call(GET, "/v1/tables/by-table-code/" + tableOf(restaurant.getCode()).getTableCode(), null, null).andExpect(status().isOk());
        call(GET, "/v1/orders/" + createOrder(restaurant.getCode(), "KIOSK") + "/detail", null, null).andExpect(status().isOk());
    }

    @Test
    void seededPasswordNoLongerWorks() throws Exception {
        for (String email : new String[]{ADMIN, OWNER_A}) {
            call(POST, "/v1/auth/login", null, Map.of("email", email, "password", "password123")).andExpect(status().isUnauthorized());
        }
        call(POST, "/v1/auth/login", null, Map.of("email", ADMIN, "password", "test-admin-password")).andExpect(status().isOk());
        call(POST, "/v1/auth/login", null, Map.of("email", OWNER_A, "password", "test-demo-password")).andExpect(status().isOk());
    }

    private RestaurantTable tableOf(String restaurantCode) {
        return em.createQuery("select t from RestaurantTable t where t.restaurantCode = :r order by t.tableNumber", RestaurantTable.class)
                .setParameter("r", restaurantCode).setMaxResults(1).getSingleResult();
    }
}
