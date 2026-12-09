package com.hortifruti.sl.hortifruti.repository.purchase;

import com.hortifruti.sl.hortifruti.model.purchase.CombinedScoreRecalculationLog;
import java.util.List;
import org.springframework.data.jpa.repository.JpaRepository;

public interface CombinedScoreRecalculationLogRepository
    extends JpaRepository<CombinedScoreRecalculationLog, Long> {

  List<CombinedScoreRecalculationLog> findByCombinedScoreIdOrderByRecalculatedAtDesc(
      Long combinedScoreId);
}
