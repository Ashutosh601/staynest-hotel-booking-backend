CREATE INDEX IF NOT EXISTS idx_inventory_city_date ON inventory (city, date);
CREATE INDEX IF NOT EXISTS idx_inventory_room_date ON inventory (room_id, date);
CREATE INDEX IF NOT EXISTS idx_inventory_hotel_date ON inventory (hotel_id, date);
CREATE INDEX IF NOT EXISTS idx_booking_user_created ON booking (user_id, created_at DESC);
CREATE INDEX IF NOT EXISTS idx_booking_hotel_created ON booking (hotel_id, created_at DESC);
CREATE INDEX IF NOT EXISTS idx_booking_status_created ON booking (booking_status, created_at);
CREATE INDEX IF NOT EXISTS idx_guest_user ON guest (user_id);

DO $$
BEGIN
    IF NOT EXISTS (SELECT 1 FROM pg_constraint WHERE conname = 'ck_room_capacity_positive') THEN
        ALTER TABLE room ADD CONSTRAINT ck_room_capacity_positive
            CHECK (total_count > 0 AND capacity > 0 AND base_price > 0) NOT VALID;
    END IF;
    IF NOT EXISTS (SELECT 1 FROM pg_constraint WHERE conname = 'ck_inventory_counts_valid') THEN
        ALTER TABLE inventory ADD CONSTRAINT ck_inventory_counts_valid
            CHECK (total_count >= 0 AND booked_count >= 0 AND reserved_count >= 0
                   AND booked_count + reserved_count <= total_count) NOT VALID;
    END IF;
    IF NOT EXISTS (SELECT 1 FROM pg_constraint WHERE conname = 'ck_inventory_price_valid') THEN
        ALTER TABLE inventory ADD CONSTRAINT ck_inventory_price_valid
            CHECK (price >= 0 AND surge_factor > 0) NOT VALID;
    END IF;
    IF NOT EXISTS (SELECT 1 FROM pg_constraint WHERE conname = 'ck_booking_dates_valid') THEN
        ALTER TABLE booking ADD CONSTRAINT ck_booking_dates_valid
            CHECK (check_out_date > check_in_date AND rooms_count > 0 AND amount >= 0) NOT VALID;
    END IF;
END $$;

CREATE TABLE IF NOT EXISTS stripe_webhook_event (
    event_id VARCHAR(255) PRIMARY KEY,
    event_type VARCHAR(120) NOT NULL,
    processed_at TIMESTAMPTZ NOT NULL
);
ALTER TABLE booking ADD COLUMN IF NOT EXISTS expires_at TIMESTAMP;
ALTER TABLE booking ADD COLUMN IF NOT EXISTS refund_id VARCHAR(255);
UPDATE booking
SET expires_at = COALESCE(created_at + INTERVAL '10 minutes', CURRENT_TIMESTAMP)
WHERE expires_at IS NULL
  AND booking_status IN ('RESERVED', 'GUESTS_ADDED', 'PAYMENTS_PENDING');
CREATE INDEX IF NOT EXISTS idx_booking_expiration
    ON booking (expires_at, id)
    WHERE booking_status IN ('RESERVED', 'GUESTS_ADDED', 'PAYMENTS_PENDING');
