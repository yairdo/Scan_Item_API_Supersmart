-- Money is always stored as BIGINT agorot (1/100 ILS). No floating point anywhere.

CREATE TABLE branch (
    id   BIGINT PRIMARY KEY,
    name VARCHAR(100) NOT NULL
);

CREATE TABLE category (
    id   BIGINT PRIMARY KEY,
    name VARCHAR(100) NOT NULL
);

CREATE TABLE product (
    id          BIGINT PRIMARY KEY,
    barcode     VARCHAR(14)  NOT NULL,
    plu         VARCHAR(5),
    name        VARCHAR(200) NOT NULL,
    category_id BIGINT       NOT NULL REFERENCES category (id),
    type        VARCHAR(10)  NOT NULL CHECK (type IN ('UNIT', 'WEIGHTED')),
    CONSTRAINT uq_product_barcode UNIQUE (barcode),
    CONSTRAINT uq_product_plu UNIQUE (plu),
    CONSTRAINT ck_weighted_has_plu CHECK (type = 'UNIT' OR plu IS NOT NULL)
);
CREATE INDEX ix_product_category ON product (category_id);

-- Price is per branch. The PK (branch_id, product_id) is also the hot lookup index.
-- For WEIGHTED products the price is per kg.
CREATE TABLE branch_price (
    branch_id      BIGINT      NOT NULL REFERENCES branch (id),
    product_id     BIGINT      NOT NULL REFERENCES product (id),
    price_agorot   BIGINT      NOT NULL CHECK (price_agorot > 0),
    pos_updated_at TIMESTAMPTZ NOT NULL, -- POS clock; protects against out-of-order updates
    version        BIGINT      NOT NULL DEFAULT 0,
    PRIMARY KEY (branch_id, product_id)
);

CREATE TABLE cart (
    id         UUID PRIMARY KEY,
    branch_id  BIGINT      NOT NULL REFERENCES branch (id),
    status     VARCHAR(30) NOT NULL CHECK (status IN ('OPEN', 'CHECKOUT_IN_PROGRESS', 'PAID')),
    version    BIGINT      NOT NULL DEFAULT 0,
    created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    updated_at TIMESTAMPTZ NOT NULL DEFAULT now()
);

-- A line snapshots everything the shopper saw at scan time (name, category, price).
CREATE TABLE cart_line (
    id                BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    cart_id           UUID         NOT NULL REFERENCES cart (id),
    product_id        BIGINT       NOT NULL REFERENCES product (id),
    barcode           VARCHAR(14)  NOT NULL,
    product_name      VARCHAR(200) NOT NULL,
    category_id       BIGINT       NOT NULL,
    type              VARCHAR(10)  NOT NULL,
    quantity          INT,
    weight_grams      INT,
    unit_price_agorot BIGINT       NOT NULL, -- per unit, or per kg for WEIGHTED
    line_total_agorot BIGINT       NOT NULL,
    created_at        TIMESTAMPTZ  NOT NULL DEFAULT now(),
    CONSTRAINT ck_line_shape CHECK (
        (type = 'UNIT' AND quantity > 0 AND weight_grams IS NULL)
            OR (type = 'WEIGHTED' AND weight_grams > 0 AND quantity IS NULL))
);
CREATE INDEX ix_cart_line_cart ON cart_line (cart_id);
-- One UNIT line per (cart, product, price): a repeat scan increments it; a scan after a price
-- change opens a new line, so already-scanned units keep the price the shopper saw.
CREATE UNIQUE INDEX ux_cart_line_unit ON cart_line (cart_id, product_id, unit_price_agorot) WHERE type = 'UNIT';

-- branch_id NULL = all branches. config is type-specific (JSONB) so new promotion types need no migration.
CREATE TABLE promotion (
    id         BIGINT PRIMARY KEY,
    type       VARCHAR(50)  NOT NULL,
    name       VARCHAR(200) NOT NULL,
    branch_id  BIGINT REFERENCES branch (id),
    valid_from TIMESTAMPTZ  NOT NULL,
    valid_to   TIMESTAMPTZ  NOT NULL,
    config     JSONB        NOT NULL,
    CONSTRAINT ck_promotion_window CHECK (valid_to > valid_from)
);
CREATE INDEX ix_promotion_branch_valid_to ON promotion (branch_id, valid_to);

-- Idempotency: the PK (cart_id, idem_key) is the final guarantee that a scan is applied once.
-- response_body is TEXT (not JSONB) so a replay is byte-identical to the original response.
CREATE TABLE idempotency_record (
    cart_id       UUID        NOT NULL REFERENCES cart (id),
    idem_key      UUID        NOT NULL,
    request_hash  VARCHAR(64) NOT NULL,
    response_body TEXT        NOT NULL,
    created_at    TIMESTAMPTZ NOT NULL DEFAULT now(),
    PRIMARY KEY (cart_id, idem_key)
);
CREATE INDEX ix_idempotency_created_at ON idempotency_record (created_at);
