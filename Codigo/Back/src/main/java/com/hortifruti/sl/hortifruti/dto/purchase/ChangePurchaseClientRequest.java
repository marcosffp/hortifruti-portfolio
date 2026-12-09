package com.hortifruti.sl.hortifruti.dto.purchase;

import jakarta.validation.constraints.NotNull;

public record ChangePurchaseClientRequest(
    @NotNull(message = "O ID do novo cliente é obrigatório") Long newClientId) {}
