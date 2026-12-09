-- A troca de cliente do agrupamento passou a reaplicar a tabela de preços do novo cliente às
-- compras vinculadas (ver CombinedScoreClientChangeService): registra quantos itens mudaram de
-- preço e o total do agrupamento antes/depois.
ALTER TABLE combined_score_client_change_log
    ADD COLUMN repriced_items INT NOT NULL DEFAULT 0,
    ADD COLUMN previous_total DECIMAL(15, 2) NULL,
    ADD COLUMN new_total DECIMAL(15, 2) NULL;
