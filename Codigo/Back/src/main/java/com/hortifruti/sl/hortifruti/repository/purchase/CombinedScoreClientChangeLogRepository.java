package com.hortifruti.sl.hortifruti.repository.purchase;

import com.hortifruti.sl.hortifruti.model.purchase.CombinedScoreClientChangeLog;
import java.util.List;
import org.springframework.data.jpa.repository.JpaRepository;

public interface CombinedScoreClientChangeLogRepository
    extends JpaRepository<CombinedScoreClientChangeLog, Long> {

  List<CombinedScoreClientChangeLog> findByCombinedScoreIdOrderByChangedAtDesc(
      Long combinedScoreId);
}
