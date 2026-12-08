ALTER TABLE room VALIDATE CONSTRAINT ck_room_capacity_positive;
ALTER TABLE inventory VALIDATE CONSTRAINT ck_inventory_counts_valid;
ALTER TABLE inventory VALIDATE CONSTRAINT ck_inventory_price_valid;
ALTER TABLE booking VALIDATE CONSTRAINT ck_booking_dates_valid;
