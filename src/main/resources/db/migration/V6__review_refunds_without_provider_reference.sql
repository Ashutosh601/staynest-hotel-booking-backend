ALTER TABLE payment_reconciliation ALTER COLUMN payment_session_id DROP NOT NULL;

INSERT INTO payment_reconciliation (booking_id, payment_session_id, idempotency_key, status, next_attempt_at, last_error)
SELECT id, NULL, 'staynest-refund-manual-review-' || id, 'REVIEW', CURRENT_TIMESTAMP,
       'Missing checkout session; operator reconciliation required'
FROM booking
WHERE booking_status = 'REFUND_PENDING'
  AND (payment_session_id IS NULL OR payment_session_id = '')
  AND NOT EXISTS (
      SELECT 1 FROM payment_reconciliation r WHERE r.booking_id = booking.id
  )
ON CONFLICT (booking_id) DO NOTHING;
