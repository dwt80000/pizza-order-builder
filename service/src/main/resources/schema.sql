CREATE TABLE IF NOT EXISTS orders (
    seq             BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    id              VARCHAR(36)  NOT NULL UNIQUE,
    idempotency_key VARCHAR(200) NOT NULL UNIQUE,
    request_hash    VARCHAR(64)  NOT NULL,
    status          VARCHAR(20)  NOT NULL,
    version         INT          NOT NULL,
    contents        CLOB         NOT NULL,
    quote           CLOB         NOT NULL
);
