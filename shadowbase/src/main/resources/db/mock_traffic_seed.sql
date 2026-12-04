-- ==============================================================================
-- Mock Production Data Seed Script for sample_shop Database
-- Project: ShadowBase (Zero-Downtime Migration Sandbox)
-- ==============================================================================

USE sample_shop;

-- 1. Insert 15 Realistic Customer Profiles
INSERT INTO customers (first_name, last_name, email, created_at) VALUES
('Aarav', 'Sharma', 'aarav.sharma@example.com', NOW() - INTERVAL 10 DAY),
('Diya', 'Patel', 'diya.patel@example.com', NOW() - INTERVAL 9 DAY),
('Vihaan', 'Verma', 'vihaan.verma@example.com', NOW() - INTERVAL 8 DAY),
('Ananya', 'Rao', 'ananya.rao@example.com', NOW() - INTERVAL 7 DAY),
('Ishaan', 'Gupta', 'ishaan.gupta@example.com', NOW() - INTERVAL 6 DAY),
('Riya', 'Singh', 'riya.singh@example.com', NOW() - INTERVAL 5 DAY),
('Kabir', 'Mehta', 'kabir.mehta@example.com', NOW() - INTERVAL 5 DAY),
('Saanvi', 'Joshi', 'saanvi.joshi@example.com', NOW() - INTERVAL 4 DAY),
('Aditya', 'Nair', 'aditya.nair@example.com', NOW() - INTERVAL 3 DAY),
('Pooja', 'Chopra', 'pooja.chopra@example.com', NOW() - INTERVAL 3 DAY),
('Rahul', 'Deshmukh', 'rahul.deshmukh@example.com', NOW() - INTERVAL 2 DAY),
('Sneha', 'Kulkarni', 'sneha.kulkarni@example.com', NOW() - INTERVAL 2 DAY),
('Vikram', 'Bose', 'vikram.bose@example.com', NOW() - INTERVAL 1 DAY),
('Tanvi', 'Iyer', 'tanvi.iyer@example.com', NOW() - INTERVAL 1 DAY),
('Rohan', 'Reddy', 'rohan.reddy@example.com', NOW())
ON DUPLICATE KEY UPDATE email=email;

-- 2. Insert 20 Realistic Customer Orders
INSERT INTO orders (customer_id, amount, status, created_at) VALUES
(1, 1499.50, 'COMPLETED', NOW() - INTERVAL 9 DAY),
(1, 299.00, 'COMPLETED', NOW() - INTERVAL 8 DAY),
(2, 4500.00, 'SHIPPED', NOW() - INTERVAL 7 DAY),
(3, 850.75, 'COMPLETED', NOW() - INTERVAL 7 DAY),
(4, 120.00, 'PENDING', NOW() - INTERVAL 6 DAY),
(5, 3290.00, 'COMPLETED', NOW() - INTERVAL 5 DAY),
(6, 499.99, 'CANCELLED', NOW() - INTERVAL 5 DAY),
(7, 1999.00, 'COMPLETED', NOW() - INTERVAL 4 DAY),
(8, 750.50, 'SHIPPED', NOW() - INTERVAL 4 DAY),
(9, 12500.00, 'COMPLETED', NOW() - INTERVAL 3 DAY),
(10, 340.00, 'PENDING', NOW() - INTERVAL 3 DAY),
(11, 2199.00, 'COMPLETED', NOW() - INTERVAL 2 DAY),
(12, 1850.25, 'SHIPPED', NOW() - INTERVAL 2 DAY),
(13, 999.00, 'COMPLETED', NOW() - INTERVAL 1 DAY),
(14, 450.00, 'COMPLETED', NOW() - INTERVAL 1 DAY),
(15, 6200.00, 'PROCESSING', NOW()),
(2, 1150.00, 'COMPLETED', NOW()),
(3, 3100.00, 'PENDING', NOW()),
(5, 780.00, 'COMPLETED', NOW()),
(8, 2400.00, 'PROCESSING', NOW());
