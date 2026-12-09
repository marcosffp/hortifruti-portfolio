package com.hortifruti.sl.hortifruti.dto.purchase;

import com.hortifruti.sl.hortifruti.model.purchase.Status;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;

public record CombinedScoreResponse(
    Long id,
    Long clientId,
    BigDecimal totalValue,
    LocalDate dueDate,
    LocalDate confirmedAt,
    Status status,
    boolean hasBillet,
    boolean hasInvoice,
    String yourNumber,
    String invoiceRef,
    LocalDateTime periodStart,
    LocalDateTime periodEnd) {}
