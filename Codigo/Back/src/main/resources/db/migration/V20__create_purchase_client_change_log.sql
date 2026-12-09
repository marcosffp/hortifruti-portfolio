-- Rastreabilidade da troca de cliente de uma compra sem agrupamento (ver PurchaseClientChangeService):
-- uma linha por troca, com cliente anterior, novo cliente, responsável e data.
CREATE TABLE IF NOT EXISTS purchase_client_change_log (
    id BIGINT AUTO_INCREMENT PRIMARY KEY,
    purchase_id BIGINT NOT NULL,
    previous_client_id BIGINT NOT NULL,
    new_client_id BIGINT NOT NULL,
    changed_by_user_id BIGINT NULL,
    changed_by_username VARCHAR(255) NULL,
    changed_at DATETIME NOT NULL,
    INDEX idx_purchase_client_change_log_purchase (purchase_id)
);
