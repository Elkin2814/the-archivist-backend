package com.thearchivist.api.account.domain.models;

/** Plan sin anuncios: precio en centavos de {@code currency} y días que cubre. */
public record Plan(String code, int priceCents, String currency, int days) {}
