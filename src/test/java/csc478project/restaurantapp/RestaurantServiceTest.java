package csc478project.restaurantapp;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.mockito.Mockito.doThrow;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;

@ExtendWith(MockitoExtension.class)
class RestaurantServiceTest {
    @Mock
    private JdbcTemplate jdbc;

    private final StaffAccountsProperties bootstrapAccounts = new StaffAccountsProperties();
    private RestaurantService service;

    @BeforeEach
    void setUp() {
        service = new RestaurantService(jdbc, bootstrapAccounts);
    }

    @Test
    void addTableRejectsNonPositiveTableNumberWithoutDatabaseWrites() {
        ApiException exception = assertThrows(ApiException.class, () -> service.addTable(0, 4));

        assertEquals(HttpStatus.BAD_REQUEST, exception.getStatus());
        verifyNoInteractions(jdbc);
    }

    @Test
    void addTableRejectsDuplicateTableNumber() {
        when(jdbc.queryForObject(
            eq("SELECT count(*) FROM dining_table WHERE table_number = ?"),
            eq(Long.class),
            eq(4)
        )).thenReturn(1L);

        ApiException exception = assertThrows(ApiException.class, () -> service.addTable(4, 4));

        assertEquals(HttpStatus.CONFLICT, exception.getStatus());
    }

    @Test
    void addTableMapsConcurrentDuplicateInsertToConflict() {
        when(jdbc.queryForObject(
            eq("SELECT count(*) FROM dining_table WHERE table_number = ?"),
            eq(Long.class),
            eq(4)
        )).thenReturn(0L);
        doThrow(new DuplicateKeyException("duplicate table number"))
            .when(jdbc)
            .update(
                eq("INSERT INTO dining_table (table_number, capacity, table_status) VALUES (?, ?, 'available')"),
                eq(4),
                eq(4)
            );

        ApiException exception = assertThrows(ApiException.class, () -> service.addTable(4, 4));

        assertEquals(HttpStatus.CONFLICT, exception.getStatus());
    }

    @Test
    void createOrderRequiresAtLeastOneItem() {
        ApiException exception = assertThrows(
            ApiException.class,
            () -> service.createOrder(1, 3, List.of())
        );

        assertEquals(HttpStatus.BAD_REQUEST, exception.getStatus());
        verifyNoInteractions(jdbc);
    }

    @Test
    void createOrderAssignsWaiterAndAddsItemsToNewOrder() {
        when(jdbc.queryForObject(
            eq("SELECT count(*) FROM dining_table WHERE table_number = ?"),
            eq(Long.class),
            eq(4)
        )).thenReturn(1L);
        when(jdbc.queryForObject(
            eq("SELECT count(*) FROM worker WHERE worker_id = ? AND role = 'WAITER' AND is_active = true"),
            eq(Long.class),
            eq(3)
        )).thenReturn(1L);
        when(jdbc.queryForObject(
            eq("SELECT count(*) FROM menu_items WHERE item_id = ? AND is_available = true"),
            eq(Long.class),
            eq(2)
        )).thenReturn(1L);
        when(jdbc.queryForList(
            eq("SELECT order_id FROM customer_order WHERE table_number = ? AND order_status IN ('open', 'preparing')"),
            eq(Integer.class),
            eq(4)
        )).thenReturn(List.of());
        when(jdbc.queryForObject(
            eq("INSERT INTO customer_order (table_number, waiter_id, order_status) VALUES (?, ?, 'open') RETURNING order_id"),
            eq(Integer.class),
            eq(4),
            eq(3)
        )).thenReturn(42);

        var result = service.createOrder(4, 3, List.of(new RestaurantService.OrderItemInput(2, 2)));

        assertEquals(42, result.get("orderId"));
        verify(jdbc).update(
            eq("UPDATE dining_table SET table_status = 'occupied' WHERE table_number = ?"),
            eq(4)
        );
        verify(jdbc).update(
            eq("INSERT INTO order_item (order_id, item_id, quantity) VALUES (?, ?, ?)"),
            eq(42),
            eq(2),
            eq(2)
        );
    }

    @Test
    void markOrderReadyUpdatesOpenOrder() {
        when(jdbc.update(
            eq("UPDATE customer_order SET order_status = 'ready' "
                + "WHERE order_id = ? AND order_status IN ('open', 'preparing')"),
            eq(42)
        )).thenReturn(1);

        service.markOrderReady(42);

        verify(jdbc).update(
            eq("UPDATE customer_order SET order_status = 'ready' "
                + "WHERE order_id = ? AND order_status IN ('open', 'preparing')"),
            eq(42)
        );
    }

    @Test
    void paymentUsesDatabaseSubtotalAndClosesOrder() {
        when(jdbc.queryForList(
            eq("SELECT order_status FROM customer_order WHERE order_id = ? FOR UPDATE"),
            eq(String.class),
            eq(42)
        )).thenReturn(List.of("ready"));
        when(jdbc.queryForObject(
            eq("SELECT COALESCE(SUM(mi.price * oi.quantity), 0) "
                + "FROM order_item oi JOIN menu_items mi ON mi.item_id = oi.item_id "
                + "WHERE oi.order_id = ?"),
            eq(BigDecimal.class),
            eq(42)
        )).thenReturn(new BigDecimal("24.99"));

        var result = service.payOrder(42, "Credit Card", new BigDecimal("2.50"));

        assertEquals(new BigDecimal("24.99"), result.get("amount"));
        assertEquals(new BigDecimal("27.49"), result.get("total"));
        verify(jdbc).update(
            eq("INSERT INTO payment (order_id, amount, tip, payment_method) VALUES (?, ?, ?, ?)"),
            eq(42),
            eq(new BigDecimal("24.99")),
            eq(new BigDecimal("2.50")),
            eq("Credit Card")
        );
        verify(jdbc).update(
            eq("UPDATE customer_order SET order_status = 'closed' WHERE order_id = ?"),
            eq(42)
        );
        verify(jdbc).update(
            eq("UPDATE dining_table SET table_status = 'available' "
                + "WHERE table_number = (SELECT table_number FROM customer_order WHERE order_id = ?) "
                + "AND NOT EXISTS (SELECT 1 FROM customer_order active_order "
                + "WHERE active_order.table_number = dining_table.table_number "
                + "AND active_order.order_id <> ? "
                + "AND active_order.order_status NOT IN ('closed', 'cancelled'))"),
            eq(42),
            eq(42)
        );
    }

    @Test
    void payOrderRejectsUnknownPaymentMethodWithoutDatabaseWrites() {
        ApiException exception = assertThrows(
            ApiException.class,
            () -> service.payOrder(42, "Wire transfer", BigDecimal.ZERO)
        );

        assertEquals(HttpStatus.BAD_REQUEST, exception.getStatus());
        verifyNoInteractions(jdbc);
    }

    @Test
    void getAllOrdersIncludesItemsAndAssignedWaiter() {
        Map<String, Object> row = new HashMap<>();
        row.put("orderId", 42);
        row.put("tableNumber", 4);
        row.put("status", "preparing");
        row.put("createdAt", LocalDateTime.of(2026, 12, 2, 12, 0));
        row.put("waiterName", "Charlie Brown");
        row.put("paidAmount", null);
        row.put("paidTip", null);
        row.put("paymentMethod", null);
        row.put("itemId", 2);
        row.put("itemName", "Stuffed Mushrooms");
        row.put("quantity", 2);
        row.put("itemPrice", new BigDecimal("8.50"));
        when(jdbc.queryForList(anyString())).thenReturn(List.of(row));

        List<Map<String, Object>> orders = service.getAllOrders();

        assertEquals(1, orders.size());
        assertEquals("Charlie Brown", orders.get(0).get("waiterName"));
        assertEquals(new BigDecimal("17.00"), orders.get(0).get("subtotal"));
        assertEquals(List.of(Map.of(
            "itemId", 2,
            "itemName", "Stuffed Mushrooms",
            "quantity", 2,
            "price", new BigDecimal("8.50")
        )), orders.get(0).get("items"));
    }

    @Test
    void getWaiterOrdersFiltersByTheSignedInWaiterProfile() {
        when(jdbc.queryForList(
            eq("SELECT w.worker_id FROM staff_account a "
                + "JOIN worker w ON w.worker_id = a.worker_id "
                + "WHERE a.username = ? AND w.role = 'WAITER' AND w.is_active = true"),
            eq(Integer.class),
            eq("jane-waiter")
        )).thenReturn(List.of(3));
        when(jdbc.queryForList(contains("WHERE co.waiter_id = ?"), eq(3))).thenReturn(List.of());

        assertEquals(List.of(), service.getWaiterOrders("Jane-Waiter"));
        verify(jdbc).queryForList(contains("WHERE co.waiter_id = ?"), eq(3));
    }

    @Test
    void getWaiterOrdersRejectsAnAccountWithoutAWaiterProfile() {
        when(jdbc.queryForList(
            eq("SELECT w.worker_id FROM staff_account a "
                + "JOIN worker w ON w.worker_id = a.worker_id "
                + "WHERE a.username = ? AND w.role = 'WAITER' AND w.is_active = true"),
            eq(Integer.class),
            eq("unknown")
        )).thenReturn(List.of());

        ApiException exception = assertThrows(
            ApiException.class,
            () -> service.getWaiterOrders("unknown")
        );

        assertEquals(HttpStatus.FORBIDDEN, exception.getStatus());
    }

    @Test
    void getWaiterOrdersCanResolveConfiguredBootstrapWaiterWorkerId() {
        StaffAccountsProperties.Account configuredWaiter = new StaffAccountsProperties.Account();
        configuredWaiter.setUsername("demo-waiter");
        configuredWaiter.setWorkerId(5);
        bootstrapAccounts.setAccounts(Map.of("waiter", configuredWaiter));
        when(jdbc.queryForList(
            eq("SELECT w.worker_id FROM staff_account a "
                + "JOIN worker w ON w.worker_id = a.worker_id "
                + "WHERE a.username = ? AND w.role = 'WAITER' AND w.is_active = true"),
            eq(Integer.class),
            eq("demo-waiter")
        )).thenReturn(List.of());
        when(jdbc.queryForList(
            eq("SELECT worker_id FROM worker "
                + "WHERE worker_id = ? AND role = 'WAITER' AND is_active = true"),
            eq(Integer.class),
            eq(5)
        )).thenReturn(List.of(5));
        when(jdbc.queryForList(contains("WHERE co.waiter_id = ?"), eq(5))).thenReturn(List.of());

        assertEquals(List.of(), service.getWaiterOrders("demo-waiter"));
    }
}
