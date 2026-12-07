CREATE TABLE app_user (
    id BIGSERIAL PRIMARY KEY,
    email VARCHAR(320) NOT NULL UNIQUE,
    password VARCHAR(100) NOT NULL,
    name VARCHAR(200),
    date_of_birth DATE,
    gender VARCHAR(40)
);
CREATE TABLE app_user_roles (
    user_id BIGINT NOT NULL REFERENCES app_user(id) ON DELETE CASCADE,
    roles VARCHAR(40) NOT NULL,
    PRIMARY KEY (user_id, roles)
);
CREATE TABLE hotel (
    id BIGSERIAL PRIMARY KEY,
    name VARCHAR(255) NOT NULL,
    city VARCHAR(255),
    photos TEXT[],
    amenities TEXT[],
    created_at TIMESTAMP,
    updated_at TIMESTAMP,
    address VARCHAR(255),
    phone_number VARCHAR(255),
    email VARCHAR(320),
    location VARCHAR(255),
    active BOOLEAN NOT NULL,
    owner_id BIGINT NOT NULL REFERENCES app_user(id)
);
CREATE TABLE room (
    id BIGSERIAL PRIMARY KEY,
    hotel_id BIGINT NOT NULL REFERENCES hotel(id),
    type VARCHAR(255) NOT NULL,
    base_price NUMERIC(10,2) NOT NULL,
    photos TEXT[],
    amenities TEXT[],
    total_count INTEGER NOT NULL,
    capacity INTEGER NOT NULL,
    created_at TIMESTAMP,
    updated_at TIMESTAMP
);
CREATE TABLE guest (
    id BIGSERIAL PRIMARY KEY,
    user_id BIGINT REFERENCES app_user(id),
    name VARCHAR(255) NOT NULL,
    gender VARCHAR(40),
    date_of_birth DATE,
    created_at TIMESTAMP,
    updated_at TIMESTAMP
);
CREATE TABLE inventory (
    id BIGSERIAL PRIMARY KEY,
    hotel_id BIGINT NOT NULL REFERENCES hotel(id),
    room_id BIGINT NOT NULL REFERENCES room(id),
    date DATE NOT NULL,
    booked_count INTEGER NOT NULL DEFAULT 0,
    reserved_count INTEGER NOT NULL DEFAULT 0,
    total_count INTEGER NOT NULL,
    surge_factor NUMERIC(5,2) NOT NULL DEFAULT 1,
    price NUMERIC(10,2) NOT NULL,
    city VARCHAR(255) NOT NULL,
    closed BOOLEAN NOT NULL DEFAULT FALSE,
    created_at TIMESTAMP,
    updated_at TIMESTAMP,
    CONSTRAINT unique_hotel_room_date UNIQUE (hotel_id, room_id, date)
);
CREATE TABLE hotel_min_price (
    id BIGSERIAL PRIMARY KEY,
    hotel_id BIGINT NOT NULL REFERENCES hotel(id),
    date DATE NOT NULL,
    price NUMERIC(10,2) NOT NULL,
    created_at TIMESTAMP,
    updated_at TIMESTAMP
);
CREATE TABLE booking (
    id BIGSERIAL PRIMARY KEY,
    hotel_id BIGINT NOT NULL REFERENCES hotel(id),
    room_id BIGINT NOT NULL REFERENCES room(id),
    user_id BIGINT NOT NULL REFERENCES app_user(id),
    rooms_count INTEGER NOT NULL,
    check_in_date DATE NOT NULL,
    check_out_date DATE NOT NULL,
    created_at TIMESTAMP,
    updated_at TIMESTAMP,
    booking_status VARCHAR(40) NOT NULL,
    guests_count INTEGER,
    amount NUMERIC(10,2) NOT NULL,
    payment_session_id VARCHAR(255) UNIQUE,
    refund_id VARCHAR(255)
);
CREATE TABLE booking_guest (
    booking_id BIGINT NOT NULL REFERENCES booking(id) ON DELETE CASCADE,
    guest_id BIGINT NOT NULL REFERENCES guest(id),
    PRIMARY KEY (booking_id, guest_id)
);

CREATE TABLE stripe_webhook_event (
    event_id VARCHAR(255) PRIMARY KEY,
    event_type VARCHAR(120) NOT NULL,
    processed_at TIMESTAMPTZ NOT NULL
);
