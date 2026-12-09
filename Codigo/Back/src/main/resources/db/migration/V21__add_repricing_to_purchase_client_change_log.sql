-- A troca de cliente de compra avulsa passou a reaplicar a tabela de preços do novo cliente
-- (ver PurchaseClientChangeService): registra quantos itens mudaram de preço e o total antes/depois.
ALTER TABLE purchase_client_change_log
    ADD COLUMN repriced_items INT NOT NULL DEFAULT 0,
    ADD COLUMN previous_total DECIMAL(15, 2) NULL,
    ADD COLUMN new_total DECIMAL(15, 2) NULL;
