-- Demo data. All barcodes carry valid EAN-13 check digits.

INSERT INTO branch (id, name) VALUES
    (1, 'Tel Aviv - Center'),
    (2, 'Haifa - North');

INSERT INTO category (id, name) VALUES
    (1, 'Snacks'),
    (2, 'Dairy'),
    (3, 'Produce'),
    (4, 'Beverages'),
    (5, 'Salads');

INSERT INTO product (id, barcode, plu, name, category_id, type) VALUES
    (1, '7290001000014', NULL,    'Bamba 80g',             1, 'UNIT'),
    (2, '7290001000021', NULL,    'Milk 3% 1L',            2, 'UNIT'),
    (3, '7290001000038', NULL,    'Cottage Cheese 250g',   2, 'UNIT'),
    (4, '7290001000045', NULL,    'Cola 1.5L',             4, 'UNIT'),
    (5, '7290001000052', NULL,    'Hummus 400g',           5, 'UNIT'),
    (6, '7290001000069', '04567', 'Yellow Cheese (deli)',  2, 'WEIGHTED'),
    (7, '7290001000076', '01234', 'Tomatoes',              3, 'WEIGHTED'),
    (8, '7290001000083', '01235', 'Cucumbers',             3, 'WEIGHTED');

-- Same products, different prices per branch. Hummus is not sold in branch 2.
INSERT INTO branch_price (branch_id, product_id, price_agorot, pos_updated_at) VALUES
    (1, 1,  590, '2026-01-01T00:00:00Z'),
    (1, 2,  620, '2026-01-01T00:00:00Z'),
    (1, 3,  549, '2026-01-01T00:00:00Z'),
    (1, 4,  790, '2026-01-01T00:00:00Z'),
    (1, 5, 1290, '2026-01-01T00:00:00Z'),
    (1, 6, 5990, '2026-01-01T00:00:00Z'),
    (1, 7,  790, '2026-01-01T00:00:00Z'),
    (1, 8,  590, '2026-01-01T00:00:00Z'),
    (2, 1,  650, '2026-01-01T00:00:00Z'),
    (2, 2,  640, '2026-01-01T00:00:00Z'),
    (2, 3,  579, '2026-01-01T00:00:00Z'),
    (2, 4,  850, '2026-01-01T00:00:00Z'),
    (2, 6, 6490, '2026-01-01T00:00:00Z'),
    (2, 7,  890, '2026-01-01T00:00:00Z'),
    (2, 8,  690, '2026-01-01T00:00:00Z');

INSERT INTO promotion (id, type, name, branch_id, valid_from, valid_to, config) VALUES
    (1, 'QUANTITY_FOR_PRICE',   '3 Bamba for 12 ILS',         NULL, '2024-01-01T00:00:00Z', '2100-01-01T00:00:00Z',
        '{"productId": 1, "quantity": 3, "priceAgorot": 1200}'),
    (2, 'PERCENT_OFF_CATEGORY', '10% off dairy',              1,    '2024-01-01T00:00:00Z', '2100-01-01T00:00:00Z',
        '{"categoryId": 2, "percent": 10}'),
    (3, 'QUANTITY_FOR_PRICE',   '2 Milk for 10 ILS',          1,    '2024-01-01T00:00:00Z', '2100-01-01T00:00:00Z',
        '{"productId": 2, "quantity": 2, "priceAgorot": 1000}'),
    (4, 'QUANTITY_FOR_PRICE',   '2 Cola for 12 ILS (expired)', NULL, '2024-01-01T00:00:00Z', '2024-12-31T00:00:00Z',
        '{"productId": 4, "quantity": 2, "priceAgorot": 1200}'),
    (5, 'PERCENT_OFF_CATEGORY', '15% off produce',            2,    '2024-01-01T00:00:00Z', '2100-01-01T00:00:00Z',
        '{"categoryId": 3, "percent": 15}');

INSERT INTO cart (id, branch_id, status) VALUES
    ('11111111-1111-1111-1111-111111111111', 1, 'OPEN'),
    ('22222222-2222-2222-2222-222222222222', 1, 'CHECKOUT_IN_PROGRESS'),
    ('33333333-3333-3333-3333-333333333333', 2, 'OPEN');
