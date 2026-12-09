-- O agrupamento passa a guardar o período usado na criação (inclusivo nas duas pontas), para que o
-- recálculo (ver CombinedScoreRecalculationService) refaça a mesma busca de compras. Agrupamentos
-- antigos ficam com NULL: o período deles nunca foi registrado e não dá para deduzi-lo com
-- segurança, então o recálculo é recusado para eles.
ALTER TABLE combined_scores
    ADD COLUMN period_start DATETIME NULL,
    ADD COLUMN period_end DATETIME NULL;

-- Rastreabilidade de cada recálculo: compras incluídas/removidas, total antes/depois e responsável.
CREATE TABLE IF NOT EXISTS combined_score_recalculation_log (
    id BIGINT AUTO_INCREMENT PRIMARY KEY,
    combined_score_id BIGINT NOT NULL,
    period_start DATETIME NOT NULL,
    period_end DATETIME NOT NULL,
    added_purchase_ids TEXT NULL,
    removed_purchase_ids TEXT NULL,
    total_purchases INT NOT NULL,
    previous_total DECIMAL(15, 2) NULL,
    new_total DECIMAL(15, 2) NULL,
    recalculated_by_user_id BIGINT NULL,
    recalculated_by_username VARCHAR(255) NULL,
    recalculated_at DATETIME NOT NULL,
    INDEX idx_cs_recalculation_log_combined_score (combined_score_id)
);
