package com.hortifruti.sl.hortifruti.repository.purchase;

import com.hortifruti.sl.hortifruti.model.purchase.PurchaseClientChangeLog;
import java.util.List;
import org.springframework.data.jpa.repository.JpaRepository;

public interface PurchaseClientChangeLogRepository
    extends JpaRepository<PurchaseClientChangeLog, Long> {

  List<PurchaseClientChangeLog> findByPurchaseIdOrderByChangedAtDesc(Long purchaseId);
}
