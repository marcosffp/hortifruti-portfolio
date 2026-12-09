-- Rastreabilidade da troca de cliente de um agrupamento (ver CombinedScoreClientChangeService):
-- uma linha por troca, com cliente anterior, novo cliente, responsável e data.
CREATE TABLE IF NOT EXISTS combined_score_client_change_log (
    id BIGINT AUTO_INCREMENT PRIMARY KEY,
    combined_score_id BIGINT NOT NULL,
    previous_client_id BIGINT NOT NULL,
    new_client_id BIGINT NOT NULL,
    transferred_purchases INT NOT NULL,
    changed_by_user_id BIGINT NULL,
    changed_by_username VARCHAR(255) NULL,
    changed_at DATETIME NOT NULL,
    INDEX idx_cs_client_change_log_combined_score (combined_score_id)
);
