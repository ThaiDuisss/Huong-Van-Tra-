-- Tiền khách đưa và tiền thối của lần thu tiền mặt tại quầy (in hoá đơn, đối soát két).
ALTER TABLE payment_transactions
    ADD COLUMN received_amount DECIMAL(14,2) NULL AFTER amount,
    ADD COLUMN change_amount DECIMAL(14,2) NULL AFTER received_amount;
