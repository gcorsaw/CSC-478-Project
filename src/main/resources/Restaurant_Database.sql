-- ============================================================================
-- GREEN OLIVES RESTAURANT DATABASE INITIALIZATION SCHEMA & TEST DATA
-- Target Dialect: PostgreSQL 16 | REQ-TRACER: CAPSTONE-DB-SCHEMA
-- ============================================================================

DROP TABLE IF EXISTS payment CASCADE;
DROP TABLE IF EXISTS order_item CASCADE;
DROP TABLE IF EXISTS customer_order CASCADE;
DROP TABLE IF EXISTS staff_account CASCADE;
DROP TABLE IF EXISTS menu_items CASCADE;
DROP TABLE IF EXISTS dining_table CASCADE;
DROP TABLE IF EXISTS worker CASCADE;

-- 1. WORKER TABLE
CREATE TABLE worker (
    worker_id SERIAL PRIMARY KEY,
    name VARCHAR(100) NOT NULL,
    role VARCHAR(50) NOT NULL, -- 'MANAGER', 'CHEF', 'WAITER', 'HOST'
    is_active BOOLEAN DEFAULT TRUE NOT NULL
);

CREATE TABLE staff_account (
    worker_id INT PRIMARY KEY REFERENCES worker(worker_id) ON DELETE CASCADE,
    username VARCHAR(32) NOT NULL UNIQUE,
    password_hash VARCHAR(100) NOT NULL,
    created_at TIMESTAMP DEFAULT CURRENT_TIMESTAMP NOT NULL
);

-- 2. DINING_TABLE TABLE (Perfect alignment with backend TableView fields)
CREATE TABLE dining_table (
    table_number INT PRIMARY KEY,
    capacity INT NOT NULL,
    table_status VARCHAR(50) DEFAULT 'available' NOT NULL -- 'available', 'occupied', 'reserved'
);

-- 3. MENU_ITEMS TABLE
CREATE TABLE menu_items (
    item_id SERIAL PRIMARY KEY,
    item_name VARCHAR(150) NOT NULL,
    category VARCHAR(50) NOT NULL, -- 'Appetizer', 'Entree', 'Dessert', 'Beverage'
    price DECIMAL(10, 2) NOT NULL,
    is_available BOOLEAN DEFAULT TRUE NOT NULL
);

-- 4. CUSTOMER_ORDER TABLE
CREATE TABLE customer_order (
    order_id SERIAL PRIMARY KEY,
    table_number INT NOT NULL REFERENCES dining_table(table_number) ON DELETE RESTRICT,
    waiter_id INT REFERENCES worker(worker_id) ON DELETE SET NULL,
    order_status VARCHAR(50) DEFAULT 'open' NOT NULL, -- 'open', 'preparing', 'ready', 'served', 'closed', 'cancelled'
    order_time TIMESTAMP DEFAULT CURRENT_TIMESTAMP NOT NULL
);

-- 5. ORDER_ITEM TABLE (Tracks individual portions and tracks beverage refills)
CREATE TABLE order_item (
    order_item_id SERIAL PRIMARY KEY,
    order_id INT NOT NULL REFERENCES customer_order(order_id) ON DELETE CASCADE,
    item_id INT NOT NULL REFERENCES menu_items(item_id) ON DELETE RESTRICT,
    quantity INT NOT NULL CHECK (quantity > 0),
    refill_count INT DEFAULT 0 NOT NULL, -- Specifically addresses REQ: Drink Refill Tracking
    special_notes TEXT
);

-- 6. PAYMENT TABLE
CREATE TABLE payment (
    payment_id SERIAL PRIMARY KEY,
    order_id INT NOT NULL UNIQUE REFERENCES customer_order(order_id) ON DELETE RESTRICT,
    amount DECIMAL(10, 2) NOT NULL,
    tip DECIMAL(10, 2) DEFAULT 0.00 NOT NULL,
    payment_method VARCHAR(50) NOT NULL, -- 'Cash', 'Credit Card', 'Mobile Pay'
    payment_time TIMESTAMP DEFAULT CURRENT_TIMESTAMP NOT NULL
);

-- ============================================================================
-- SEED DATA INSERTIONS
-- ============================================================================
INSERT INTO worker (name, role, is_active) VALUES 
('Alice Smith', 'MANAGER', true),
('Bob Jones', 'CHEF', true),
('Charlie Brown', 'WAITER', true),
('Diana Prince', 'HOST', true),
('Evan Wright', 'WAITER', true);

INSERT INTO dining_table (table_number, capacity, table_status) VALUES 
(1, 2, 'occupied'),
(2, 4, 'available'),
(3, 4, 'occupied'),
(4, 6, 'available'),
(5, 2, 'reserved');

INSERT INTO menu_items (item_name, category, price, is_available) VALUES 
('Garlic Bread with Cheese', 'Appetizer', 6.99, true),
('Stuffed Mushrooms', 'Appetizer', 8.50, true),
('Grilled Salmon Steaks', 'Entree', 24.99, true),
('Prime Rib Eye Steak', 'Entree', 29.99, true),
('Fettuccine Alfredo', 'Entree', 18.99, true),
('Warm Chocolate Lava Cake', 'Dessert', 7.50, true),
('New York Cheesecake', 'Dessert', 6.99, true),
('Iced Lemon Tea', 'Beverage', 2.99, true),
('Craft IPA Beer', 'Beverage', 6.50, true);

INSERT INTO customer_order (table_number, waiter_id, order_status, order_time) VALUES 
(1, 3, 'preparing', CURRENT_TIMESTAMP - INTERVAL '25 minutes'),
(3, 5, 'open', CURRENT_TIMESTAMP - INTERVAL '10 minutes');

INSERT INTO order_item (order_id, item_id, quantity, refill_count, special_notes) VALUES 
(1, 1, 1, 0, 'Extra cheese please'),  
(1, 4, 1, 0, 'Medium rare'),          
(1, 8, 2, 3, 'Tracked 3 initial refills'), -- Drink item tracking explicitly seeded                  
(2, 2, 1, 0, NULL);

INSERT INTO customer_order (table_number, waiter_id, order_status, order_time) VALUES 
(2, 3, 'closed', CURRENT_TIMESTAMP - INTERVAL '2 hours');

INSERT INTO order_item (order_id, item_id, quantity, refill_count, special_notes) VALUES 
(3, 3, 1, 0, NULL),                   
(3, 9, 1, 0, NULL);                   

INSERT INTO payment (order_id, amount, tip, payment_method, payment_time) VALUES 
(3, 31.49, 6.00, 'Credit Card', CURRENT_TIMESTAMP - INTERVAL '1 hour 30 minutes');

-- ============================================================================
-- CRUCIAL CAPSTONE RUBRIC AUTO-INCREMENT FIXES
-- Forces the internal sequence tables to shift safely past our seeded data identifiers
-- ============================================================================
SELECT setval(pg_get_serial_sequence('worker', 'worker_id'), COALESCE(max(worker_id), 1)) FROM worker;
SELECT setval(pg_get_serial_sequence('menu_items', 'item_id'), COALESCE(max(item_id), 1)) FROM menu_items;
SELECT setval(pg_get_serial_sequence('customer_order', 'order_id'), COALESCE(max(order_id), 1)) FROM customer_order;
SELECT setval(pg_get_serial_sequence('order_item', 'order_item_id'), COALESCE(max(order_item_id), 1)) FROM order_item;
SELECT setval(pg_get_serial_sequence('payment', 'payment_id'), COALESCE(max(payment_id), 1)) FROM payment;
