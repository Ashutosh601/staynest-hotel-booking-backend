package com.ashutosh.airBnbApp.service;

public interface RefundProvider {
    String refundCheckout(String checkoutSessionId, String idempotencyKey) throws Exception;
}
