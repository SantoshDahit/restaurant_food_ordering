package com.restaurant.api;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.restaurant.api.entity.MenuItem;
import com.restaurant.api.entity.Restaurant;
import com.restaurant.api.entity.User;
import com.restaurant.api.gateway.esewa.EsewaClient;
import com.restaurant.api.gateway.fonepay.FonepayGateway;
import com.restaurant.api.repository.restaurant.RestaurantRepository;
import com.restaurant.api.repository.user.UserJpaRepository;
import com.restaurant.api.security.JwtTokenProvider;
import jakarta.persistence.EntityManager;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders;
import org.springframework.transaction.annotation.Transactional;

import java.util.Map;

/** Full app on a real MySQL, using the V6 demo restaurants. Rolls back after each test. */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles({"common", "security", "flyway", "test"})
@Transactional
public abstract class IntegrationTestBase {

    protected static final String OWNER_A = "ram.thapa@himalayan.np";
    protected static final String OWNER_B = "sita.sharma@annapurna.np";
    protected static final String ADMIN = "admin@platform.np";
    protected static final String STAFF = "bikash.lama@staff.np";

    @Autowired protected MockMvc mockMvc;
    @Autowired protected ObjectMapper objectMapper;
    @Autowired protected EntityManager em;
    @Autowired protected UserJpaRepository users;
    @Autowired protected RestaurantRepository restaurants;
    @Autowired private JwtTokenProvider tokens;
    @MockBean protected EsewaClient esewaClient;
    @MockBean protected FonepayGateway fonepayGateway;

    protected User user(String email) {
        return users.findByEmailAndDeletedAtIsNull(email).orElseThrow();
    }

    protected Restaurant restaurantOf(String email) {
        return restaurants.findByUserCode(user(email).getCode()).orElseThrow();
    }

    protected MenuItem menuItemOf(String restaurantCode) {
        return em.createQuery("select m from MenuItem m where m.restaurantCode = :r order by m.price, m.code", MenuItem.class)
                .setParameter("r", restaurantCode).setMaxResults(1).getSingleResult();
    }

    protected String bearer(String email) {
        User user = user(email);
        return "Bearer " + tokens.generateAccessToken(user.getCode(), user.getRole().name());
    }

    /** Sends a request; {@code email} null means an anonymous customer. */
    protected ResultActions call(HttpMethod method, String path, String email, Object body) throws Exception {
        var request = MockMvcRequestBuilders.request(method, path).contentType(MediaType.APPLICATION_JSON);
        if (email != null) {
            request.header("Authorization", bearer(email));
        }
        if (body != null) request.content(objectMapper.writeValueAsString(body));
        return mockMvc.perform(request);
    }

    protected JsonNode json(ResultActions actions) throws Exception {
        return objectMapper.readTree(actions.andReturn().getResponse().getContentAsString());
    }

    protected String createOrder(String restaurantCode, String type) throws Exception {
        return json(call(HttpMethod.POST, "/v1/orders", null,
                Map.of("restaurantCode", restaurantCode, "orderType", type))).path("code").asText();
    }

    protected ResultActions addItem(String email, String orderCode, String menuItemCode, int quantity) throws Exception {
        return call(HttpMethod.POST, "/v1/orders/" + orderCode + "/items", email,
                Map.of("menuItemCode", menuItemCode, "quantity", quantity));
    }
}
