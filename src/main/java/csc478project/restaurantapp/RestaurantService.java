package csc478project.restaurantapp;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import org.springframework.http.HttpStatus;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Validates restaurant business rules and performs database operations.
 */
@Service
public class RestaurantService {
    public record OrderItemInput(Integer itemId, Integer quantity) {}

    private static final Set<String> PAYMENT_METHODS = Set.of("Cash", "Credit Card", "Mobile Pay");
    private static final Set<String> PAYABLE_ORDER_STATUSES = Set.of("open", "preparing", "ready", "served");
    private final JdbcTemplate jdbc;
    private final StaffAccountsProperties bootstrapAccounts;

    public RestaurantService(JdbcTemplate jdbc, StaffAccountsProperties bootstrapAccounts) {
        this.jdbc = jdbc;
        this.bootstrapAccounts = bootstrapAccounts;
    }

    public List<Map<String, Object>> getTables() {
        return jdbc.queryForList(
            "SELECT table_number AS \"tableNumber\", capacity, table_status AS \"status\" FROM dining_table ORDER BY table_number"
        );
    }

    public Map<String, String> addTable(Integer tableNumber, Integer capacity) {
        if (tableNumber == null || tableNumber < 1) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "Table number must be a positive whole number.");
        }
        if (capacity == null || capacity < 1 || capacity > 20) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "Capacity must be a whole number from 1 to 20.");
        }

        Long existingTables = jdbc.queryForObject(
            "SELECT count(*) FROM dining_table WHERE table_number = ?", Long.class, tableNumber
        );
        if (existingTables != null && existingTables > 0) {
            throw new ApiException(HttpStatus.CONFLICT, "That table number is already in use.");
        }

        try {
            jdbc.update(
                "INSERT INTO dining_table (table_number, capacity, table_status) VALUES (?, ?, 'available')",
                tableNumber, capacity
            );
        } catch (DuplicateKeyException exception) {
            throw new ApiException(HttpStatus.CONFLICT, "That table number is already in use.");
        }
        return Map.of("message", "Table configuration saved securely.");
    }

    @Transactional
    public Map<String, Object> createOrder(
        Integer tableNumber,
        Integer waiterId,
        List<OrderItemInput> items
    ) {
        // Validate every reference before opening or extending an order so bad
        // input cannot leave a partial order or a newly occupied table.
        if (tableNumber == null || waiterId == null || items == null || items.isEmpty()) {
            throw new ApiException(
                HttpStatus.BAD_REQUEST,
                "A table, waiter, and at least one item are required."
            );
        }

        Long existingTables = jdbc.queryForObject(
            "SELECT count(*) FROM dining_table WHERE table_number = ?", Long.class, tableNumber
        );
        if (existingTables == null || existingTables == 0) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "Select an existing table.");
        }

        Long activeWaiters = jdbc.queryForObject(
            "SELECT count(*) FROM worker WHERE worker_id = ? AND role = 'WAITER' AND is_active = true",
            Long.class, waiterId
        );
        if (activeWaiters == null || activeWaiters == 0) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "Select an active waiter.");
        }

        List<OrderItemInput> validatedItems = new ArrayList<>();
        for (OrderItemInput item : items) {
            if (item == null || item.itemId() == null || item.itemId() < 1
                || item.quantity() == null || item.quantity() < 1) {
                throw new ApiException(
                    HttpStatus.BAD_REQUEST,
                    "Menu item IDs and quantities must be positive whole numbers."
                );
            }

            Long availableItems = jdbc.queryForObject(
                "SELECT count(*) FROM menu_items WHERE item_id = ? AND is_available = true",
                Long.class, item.itemId()
            );
            if (availableItems == null || availableItems == 0) {
                throw new ApiException(HttpStatus.BAD_REQUEST, "Select an available menu item.");
            }
            validatedItems.add(item);
        }

        List<Integer> existingOrders = jdbc.queryForList(
            "SELECT order_id FROM customer_order WHERE table_number = ? AND order_status IN ('open', 'preparing')",
            Integer.class, tableNumber
        );

        int orderId;
        if (!existingOrders.isEmpty()) {
            orderId = existingOrders.get(0);
            jdbc.update("UPDATE customer_order SET waiter_id = ? WHERE order_id = ?", waiterId, orderId);
        } else {
            Integer newOrderId = jdbc.queryForObject(
                "INSERT INTO customer_order (table_number, waiter_id, order_status) VALUES (?, ?, 'open') RETURNING order_id",
                Integer.class, tableNumber, waiterId
            );
            if (newOrderId == null) {
                throw new IllegalStateException("The database did not return the new order ID.");
            }
            orderId = newOrderId;
            jdbc.update(
                "UPDATE dining_table SET table_status = 'occupied' WHERE table_number = ?", tableNumber
            );
        }

        for (OrderItemInput item : validatedItems) {
            jdbc.update(
                "INSERT INTO order_item (order_id, item_id, quantity) VALUES (?, ?, ?)",
                orderId, item.itemId(), item.quantity()
            );
        }

        return Map.of("orderId", orderId, "message", "Items batched successfully.");
    }

    public void incrementBeverageRefill(int orderId, int itemId) {
        int updatedRows = jdbc.update(
            "UPDATE order_item SET refill_count = refill_count + 1 WHERE order_id = ? AND item_id = ?",
            orderId, itemId
        );
        if (updatedRows == 0) {
            throw new ApiException(HttpStatus.NOT_FOUND, "Order item was not found.");
        }
    }

    @Transactional
    public void markOrderReady(int orderId) {
        int updatedRows = jdbc.update(
            "UPDATE customer_order SET order_status = 'ready' "
                + "WHERE order_id = ? AND order_status IN ('open', 'preparing')",
            orderId
        );
        if (updatedRows > 0) {
            return;
        }

        List<String> statuses = jdbc.queryForList(
            "SELECT order_status FROM customer_order WHERE order_id = ?", String.class, orderId
        );
        if (statuses.isEmpty()) {
            throw new ApiException(HttpStatus.NOT_FOUND, "Order was not found.");
        }
        if (!"ready".equals(statuses.get(0))) {
            throw new ApiException(
                HttpStatus.CONFLICT,
                "Only open or preparing orders can be marked ready."
            );
        }
    }

    @Transactional
    public Map<String, Object> payOrder(int orderId, String paymentMethod, BigDecimal tip) {
        if (paymentMethod == null || !PAYMENT_METHODS.contains(paymentMethod)) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "Select a valid payment method.");
        }
        if (tip == null || tip.signum() < 0 || tip.stripTrailingZeros().scale() > 2
            || tip.compareTo(new BigDecimal("99999999.99")) > 0) {
            throw new ApiException(
                HttpStatus.BAD_REQUEST,
                "Tip must be a non-negative amount with no more than two decimal places."
            );
        }

        List<String> statuses = jdbc.queryForList(
            "SELECT order_status FROM customer_order WHERE order_id = ? FOR UPDATE",
            String.class,
            orderId
        );
        if (statuses.isEmpty()) {
            throw new ApiException(HttpStatus.NOT_FOUND, "Order was not found.");
        }
        if (!PAYABLE_ORDER_STATUSES.contains(statuses.get(0))) {
            throw new ApiException(HttpStatus.CONFLICT, "This order cannot be paid in its current state.");
        }

        BigDecimal amount = jdbc.queryForObject(
            "SELECT COALESCE(SUM(mi.price * oi.quantity), 0) "
                + "FROM order_item oi JOIN menu_items mi ON mi.item_id = oi.item_id "
                + "WHERE oi.order_id = ?",
            BigDecimal.class,
            orderId
        );
        if (amount == null || amount.signum() <= 0) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "An order with items is required for payment.");
        }
        jdbc.update(
            "INSERT INTO payment (order_id, amount, tip, payment_method) VALUES (?, ?, ?, ?)",
            orderId, amount, tip, paymentMethod
        );
        jdbc.update(
            "UPDATE customer_order SET order_status = 'closed' WHERE order_id = ?",
            orderId
        );
        jdbc.update(
            "UPDATE dining_table SET table_status = 'available' "
                + "WHERE table_number = (SELECT table_number FROM customer_order WHERE order_id = ?) "
                + "AND NOT EXISTS (SELECT 1 FROM customer_order active_order "
                + "WHERE active_order.table_number = dining_table.table_number "
                + "AND active_order.order_id <> ? "
                + "AND active_order.order_status NOT IN ('closed', 'cancelled'))",
            orderId, orderId
        );

        return Map.of(
            "orderId", orderId,
            "amount", amount,
            "tip", tip,
            "total", amount.add(tip),
            "paymentMethod", paymentMethod,
            "message", "Payment recorded successfully."
        );
    }

    public List<Map<String, Object>> getAllOrders() {
        return getOrders(null);
    }

    public List<Map<String, Object>> getWaiterOrders(String username) {
        String normalizedUsername = username == null ? "" : username.trim().toLowerCase(Locale.ROOT);
        List<Integer> waiterIds = jdbc.queryForList(
            "SELECT w.worker_id FROM staff_account a "
                + "JOIN worker w ON w.worker_id = a.worker_id "
                + "WHERE a.username = ? AND w.role = 'WAITER' AND w.is_active = true",
            Integer.class,
            normalizedUsername
        );
        if (waiterIds.isEmpty()) {
            Integer configuredWorkerId = null;
            for (Map.Entry<String, StaffAccountsProperties.Account> entry
                : bootstrapAccounts.getAccounts().entrySet()) {
                StaffAccountsProperties.Account account = entry.getValue();
                if ("WAITER".equalsIgnoreCase(entry.getKey())
                    && account != null
                    && account.getUsername() != null
                    && normalizedUsername.equals(account.getUsername().trim().toLowerCase(Locale.ROOT))) {
                    configuredWorkerId = account.getWorkerId();
                    break;
                }
            }
            if (configuredWorkerId != null) {
                waiterIds = jdbc.queryForList(
                    "SELECT worker_id FROM worker "
                        + "WHERE worker_id = ? AND role = 'WAITER' AND is_active = true",
                    Integer.class,
                    configuredWorkerId
                );
            }
        }
        if (waiterIds.isEmpty()) {
            throw new ApiException(
                HttpStatus.FORBIDDEN,
                "Your account is not linked to an active waiter profile."
            );
        }
        return getOrders(waiterIds.get(0));
    }

    private List<Map<String, Object>> getOrders(Integer waiterId) {
        String query = "SELECT co.order_id AS \"orderId\", co.table_number AS \"tableNumber\", "
                + "co.order_status AS \"status\", co.order_time AS \"createdAt\", "
                + "COALESCE(w.name, 'Unassigned') AS \"waiterName\", "
                + "p.amount AS \"paidAmount\", p.tip AS \"paidTip\", "
                + "p.payment_method AS \"paymentMethod\", oi.item_id AS \"itemId\", "
                + "mi.item_name AS \"itemName\", oi.quantity, mi.price AS \"itemPrice\" "
                + "FROM customer_order co "
                + "LEFT JOIN worker w ON w.worker_id = co.waiter_id "
                + "LEFT JOIN payment p ON p.order_id = co.order_id "
                + "LEFT JOIN order_item oi ON oi.order_id = co.order_id "
                + "LEFT JOIN menu_items mi ON mi.item_id = oi.item_id "
                + (waiterId == null ? "" : "WHERE co.waiter_id = ? ")
                + "ORDER BY co.order_id DESC, oi.order_item_id";
        List<Map<String, Object>> rows = waiterId == null
            ? jdbc.queryForList(query)
            : jdbc.queryForList(query, waiterId);
        Map<Integer, Map<String, Object>> ordersById = new LinkedHashMap<>();
        Map<Integer, List<Map<String, Object>>> itemsByOrder = new HashMap<>();
        for (Map<String, Object> row : rows) {
            Integer orderId = (Integer) row.get("orderId");
            Map<String, Object> order = ordersById.computeIfAbsent(orderId, ignored -> {
                Map<String, Object> newOrder = new LinkedHashMap<>();
                newOrder.put("orderId", orderId);
                newOrder.put("tableNumber", row.get("tableNumber"));
                newOrder.put("status", row.get("status"));
                newOrder.put("createdAt", row.get("createdAt"));
                newOrder.put("waiterName", row.get("waiterName"));
                List<Map<String, Object>> items = new ArrayList<>();
                itemsByOrder.put(orderId, items);
                newOrder.put("items", items);
                newOrder.put("subtotal", BigDecimal.ZERO);
                newOrder.put("paid", row.get("paymentMethod") != null);
                newOrder.put("paidAmount", row.get("paidAmount") == null
                    ? BigDecimal.ZERO : row.get("paidAmount"));
                newOrder.put("paidTip", row.get("paidTip") == null
                    ? BigDecimal.ZERO : row.get("paidTip"));
                newOrder.put("paymentMethod", row.get("paymentMethod"));
                return newOrder;
            });
            if (row.get("itemId") != null) {
                BigDecimal itemPrice = (BigDecimal) row.get("itemPrice");
                Integer quantity = (Integer) row.get("quantity");
                itemsByOrder.get(orderId).add(Map.of(
                    "itemId", row.get("itemId"),
                    "itemName", row.get("itemName"),
                    "quantity", quantity,
                    "price", itemPrice
                ));
                BigDecimal subtotal = (BigDecimal) order.get("subtotal");
                order.put("subtotal", subtotal.add(itemPrice.multiply(BigDecimal.valueOf(quantity))));
            }
        }
        return new ArrayList<>(ordersById.values());
    }

    public Map<String, Object> getOwnerSummary() {
        long activeWorkers = count("SELECT count(*) FROM worker WHERE is_active");
        long totalTables = count("SELECT count(*) FROM dining_table");
        long occupiedTables = count("SELECT count(*) FROM dining_table WHERE table_status = 'occupied'");
        long totalOrders = count("SELECT count(*) FROM customer_order");
        long openOrders = count("SELECT count(*) FROM customer_order WHERE order_status = 'open'");
        BigDecimal collected = jdbc.queryForObject(
            "SELECT COALESCE(sum(amount + tip), 0) FROM payment", BigDecimal.class
        );

        Map<String, Object> summary = new HashMap<>();
        summary.put("activeWorkers", activeWorkers);
        summary.put("totalTables", totalTables);
        summary.put("occupiedTables", occupiedTables);
        summary.put("totalOrders", totalOrders);
        summary.put("openOrders", openOrders);
        summary.put("collected", collected);
        return summary;
    }

    public Map<String, Object> getAdminHealth() {
        Map<String, Object> health = new HashMap<>();
        health.put("database", "HEALTHY — PostgreSQL 16 Active");
        health.put("checkedAt", new java.util.Date().toString());
        health.put("workers", count("SELECT count(*) FROM worker"));
        health.put("tables", count("SELECT count(*) FROM dining_table"));
        health.put("orders", count("SELECT count(*) FROM customer_order"));
        return health;
    }

    public List<Map<String, Object>> getWaiters() {
        return jdbc.queryForList(
            "SELECT worker_id AS \"waiterId\", name AS \"firstName\", 'Staff' AS \"lastName\", is_active AS \"active\" FROM worker WHERE role = 'WAITER'"
        );
    }

    public List<Map<String, Object>> getMenu() {
        return jdbc.queryForList(
            "SELECT item_id AS \"itemId\", item_name AS \"itemName\", category, price FROM menu_items WHERE is_available = true"
        );
    }

    private long count(String sql) {
        Long result = jdbc.queryForObject(sql, Long.class);
        if (result == null) {
            throw new IllegalStateException("A database count query returned no result.");
        }
        return result;
    }
}
