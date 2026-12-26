package com.restaurant.api.config;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.CommandLineRunner;
import org.springframework.context.annotation.Profile;
import org.springframework.core.annotation.Order;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

import java.math.BigDecimal;
import java.sql.Date;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.UUID;

/**
 * Demo profile only: keeps the last 30 days of made-up sales in place so the
 * dashboards always look alive. Each start fills only the days that have no
 * orders, closes demo orders left open on earlier days, and puts a few live
 * orders on tables T1/T2 today (T3/T4 stay free for visitors to try).
 */
@Slf4j
@Component
@Profile("demo")
@Order(0) // before ReceiptBackfillRunner, which would add receipts one at a time
@RequiredArgsConstructor
public class DemoDataRunner implements CommandLineRunner {
    private static final int DAYS = 30;
    private static final int OPENING_HOUR = 10;
    /** Kiosk code -> typical orders per day. */
    private static final Map<String, Integer> RESTAURANTS = Map.of("HIMAKL", 16, "ANNAPL", 7, "THAKAL", 5);

    private final JdbcTemplate jdbc;
    private final TransactionTemplate tx;
    private final ObjectMapper objectMapper;

    private record Item(String code, String name, BigDecimal price) {}
    private record Table(String code, String number) {}

    private static class Batch {
        final List<Object[]> orders = new ArrayList<>();
        final List<Object[]> items = new ArrayList<>();
        final List<Object[]> payments = new ArrayList<>();
        final List<Object[]> receipts = new ArrayList<>();
        final List<Object[]> occupied = new ArrayList<>();
    }

    @Override
    public void run(String... args) {
        RESTAURANTS.forEach((kiosk, perDay) -> {
            try {
                Integer added = tx.execute(status -> fill(kiosk, perDay));
                if (added != null && added > 0) log.info("Added {} demo orders for {}.", added, kiosk);
            } catch (Exception e) {
                log.warn("Demo data for {} failed; the app still works without it.", kiosk, e);
            }
        });
    }

    private int fill(String kiosk, int perDay) {
        List<String[]> found = jdbc.query("SELECT code, name FROM restaurant WHERE kiosk_code = ? AND deleted_at IS NULL",
                (rs, i) -> new String[]{rs.getString(1), rs.getString(2)}, kiosk);
        if (found.isEmpty()) return 0;
        String restaurant = found.get(0)[0];
        String restaurantName = found.get(0)[1];
        LocalDate today = LocalDate.now();
        closeStaleOrders(restaurant, today);

        List<Item> menu = jdbc.query("SELECT code, name, price FROM menu_item WHERE restaurant_code = ? AND deleted_at IS NULL ORDER BY name",
                (rs, i) -> new Item(rs.getString(1), rs.getString(2), rs.getBigDecimal(3)), restaurant);
        List<Table> tables = jdbc.query("SELECT code, table_number FROM restaurant_table WHERE restaurant_code = ? AND deleted_at IS NULL ORDER BY table_number",
                (rs, i) -> new Table(rs.getString(1), rs.getString(2)), restaurant);
        if (menu.isEmpty() || tables.size() < 2) return 0;
        Set<LocalDate> covered = new HashSet<>(jdbc.query(
                "SELECT DISTINCT business_date FROM orders WHERE restaurant_code = ? AND business_date >= ?",
                (rs, i) -> rs.getDate(1).toLocalDate(), restaurant, Date.valueOf(today.minusDays(DAYS))));

        Batch batch = new Batch();
        for (LocalDate day = today.minusDays(DAYS - 1); !day.isAfter(today); day = day.plusDays(1)) {
            if (!covered.contains(day)) {
                fillDay(batch, kiosk, restaurant, restaurantName, day, day.equals(today), perDay, menu, tables);
            }
        }
        insert(batch);
        return batch.orders.size();
    }

    private void closeStaleOrders(String restaurant, LocalDate today) {
        Object[] args = {restaurant, Date.valueOf(today)};
        String stale = "restaurant_code = ? AND business_date < ? AND status NOT IN ('COMPLETED','CANCELLED')";
        jdbc.update("UPDATE restaurant_table SET status = 'AVAILABLE' WHERE code IN "
                + "(SELECT table_code FROM orders WHERE " + stale + " AND table_code IS NOT NULL)", args);
        jdbc.update("UPDATE orders SET status = 'COMPLETED' WHERE " + stale, args);
    }

    private void fillDay(Batch batch, String kiosk, String restaurant, String restaurantName, LocalDate day,
                         boolean today, int perDay, List<Item> menu, List<Table> tables) {
        Random random = new Random((kiosk + day).hashCode());
        boolean weekend = day.getDayOfWeek().getValue() >= 6;
        int count = (int) Math.round(perDay * (weekend ? 1.4 : 1.0) * (0.8 + random.nextDouble() * 0.4));

        List<LocalDateTime> times = new ArrayList<>();
        for (int i = 0; i < count; i++) {
            times.add(day.atTime(OPENING_HOUR, 0).plusMinutes(random.nextInt(11 * 60)));
        }
        times.sort(Comparator.naturalOrder());

        int ticket = 100;
        LocalDateTime now = LocalDateTime.now();
        for (LocalDateTime at : times) {
            if (today && at.isAfter(now.minusMinutes(45))) break;
            String[] types = {"QR_ORDER", "QR_ORDER", "DINE_IN", "KIOSK", "TAKEAWAY"};
            String type = types[random.nextInt(types.length)];
            Table table = type.equals("QR_ORDER") || type.equals("DINE_IN") ? tables.get(random.nextInt(tables.size())) : null;
            String status = random.nextInt(25) == 0 ? "CANCELLED" : "COMPLETED";
            addOrder(batch, random, kiosk, restaurant, restaurantName, day, ticket++, at, type, table, status, menu);
        }
        if (today) {
            LocalDateTime at = now.isBefore(day.atTime(0, 30)) ? day.atStartOfDay() : now.minusMinutes(25);
            addOrder(batch, random, kiosk, restaurant, restaurantName, day, ticket++, at, "QR_ORDER", tables.get(0), "PREPARING", menu);
            addOrder(batch, random, kiosk, restaurant, restaurantName, day, ticket++, at.plusMinutes(12), "DINE_IN", tables.get(1), "PENDING", menu);
            addOrder(batch, random, kiosk, restaurant, restaurantName, day, ticket, at.plusMinutes(5), "KIOSK", null, "READY", menu);
        }
    }

    private void addOrder(Batch batch, Random random, String kiosk, String restaurant, String restaurantName,
                          LocalDate day, int ticket, LocalDateTime at, String type, Table table, String status, List<Item> menu) {
        String order = UUID.randomUUID().toString();
        String orderNumber = "ORD-" + kiosk + "-" + day.toString().replace("-", "") + "-" + ticket;
        String tableCode = table == null ? null : table.code();

        BigDecimal total = BigDecimal.ZERO;
        List<Map<String, Object>> snapshot = new ArrayList<>();
        Set<Integer> picked = new HashSet<>();
        int lines = 1 + random.nextInt(4);
        for (int i = 0; i < lines; i++) {
            // Squaring favours the start of the list, so some dishes are clear best sellers.
            int index = (int) (Math.pow(random.nextDouble(), 2) * menu.size());
            if (!picked.add(index)) continue;
            Item item = menu.get(index);
            int quantity = 1 + random.nextInt(3);
            BigDecimal lineTotal = item.price().multiply(BigDecimal.valueOf(quantity));
            total = total.add(lineTotal);
            batch.items.add(new Object[]{UUID.randomUUID().toString(), order, item.code(), quantity, item.price(), lineTotal, status, at});
            snapshot.add(Map.of("menuItemCode", item.code(), "name", item.name(), "quantity", quantity,
                    "unitPrice", item.price(), "totalPrice", lineTotal));
        }
        batch.orders.add(new Object[]{order, restaurant, tableCode, orderNumber, ticket, Date.valueOf(day), type, status, total, total, at, at});

        boolean open = status.equals("PREPARING") || status.equals("PENDING");
        if (open) batch.occupied.add(new Object[]{tableCode});
        if (open || status.equals("CANCELLED")) return;

        String payment = UUID.randomUUID().toString();
        String[] methods = {"CASH", "CASH", "ESEWA", "FONEPAY", "FONEPAY", "POS"};
        String method = methods[random.nextInt(methods.length)];
        LocalDateTime paidAt = at.plusMinutes(3);
        batch.payments.add(new Object[]{payment, restaurant, order, method, total, paidAt, paidAt, paidAt});
        batch.receipts.add(new Object[]{UUID.randomUUID().toString(), ticket, Date.valueOf(day), restaurant, order, payment,
                total, total, method, restaurantName, orderNumber, table == null ? null : table.number(), toJson(snapshot), paidAt, paidAt, paidAt});
    }

    private void insert(Batch batch) {
        jdbc.batchUpdate("INSERT INTO orders (code, restaurant_code, table_code, order_number, ticket_number, business_date, order_type, status, subtotal, total_amount, created_at, updated_at) VALUES (?,?,?,?,?,?,?,?,?,?,?,?)", batch.orders);
        jdbc.batchUpdate("INSERT INTO order_item (code, order_code, menu_item_code, quantity, unit_price, total_price, status, created_at) VALUES (?,?,?,?,?,?,?,?)", batch.items);
        jdbc.batchUpdate("INSERT INTO payment (code, restaurant_code, order_code, payment_method, amount, status, processed_at, created_at, updated_at) VALUES (?,?,?,?,?,'COMPLETED',?,?,?)", batch.payments);
        jdbc.batchUpdate("INSERT INTO receipt (code, receipt_number, business_date, restaurant_code, order_code, payment_code, subtotal, total_amount, payment_method, payment_status, restaurant_name_snapshot, order_number_snapshot, table_number_snapshot, items_json, issued_at, created_at, updated_at) VALUES (?,?,?,?,?,?,?,?,?,'COMPLETED',?,?,?,?,?,?,?)", batch.receipts);
        jdbc.batchUpdate("UPDATE restaurant_table SET status = 'OCCUPIED' WHERE code = ?", batch.occupied);
    }

    private String toJson(List<Map<String, Object>> items) {
        try {
            return objectMapper.writeValueAsString(items);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException(e);
        }
    }
}
