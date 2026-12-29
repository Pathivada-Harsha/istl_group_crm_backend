-- PROD (MariaDB) version of tender_performance_security.sql.
-- No stored procedures: the prod user has no routine privilege (error 1370).
-- Idempotent: safe to run more than once. Run the whole file.

CREATE TABLE IF NOT EXISTS tender_performance_securities (
  id                 BIGINT AUTO_INCREMENT PRIMARY KEY,
  tender_id          BIGINT        NOT NULL,
  instrument_type    VARCHAR(60)   NULL,
  amount             DECIMAL(18,2) NULL,
  bg_number          VARCHAR(120)  NULL,
  issuing_bank       VARCHAR(200)  NULL,
  issuing_branch     VARCHAR(200)  NULL,
  beneficiary_name   VARCHAR(300)  NULL,
  issue_date         DATE          NULL,
  valid_till         DATE          NULL,
  claim_period_till  DATE          NULL,
  paid_from_account  VARCHAR(200)  NULL,
  reference_no       VARCHAR(120)  NULL,
  status             VARCHAR(40)   NULL,
  submitted_date     DATE          NULL,
  released_date      DATE          NULL,
  released_amount    DECIMAL(18,2) NULL,
  notes              TEXT          NULL,
  file_data          LONGBLOB      NULL,
  file_name          VARCHAR(500)  NULL,
  file_type          VARCHAR(100)  NULL,
  file_size          BIGINT        NULL,
  created_by         BIGINT        NULL,
  created_at         DATETIME      NOT NULL,
  updated_at         DATETIME      NOT NULL,
  deleted_at         DATETIME      NULL,
  INDEX idx_tps_tender_id (tender_id)
);

ALTER TABLE order_book ADD COLUMN IF NOT EXISTS tender_id BIGINT NULL;
ALTER TABLE order_book ADD INDEX IF NOT EXISTS idx_ob_tender_id (tender_id);

UPDATE order_book ob
  JOIN customers c ON c.id = ob.customer_id
   SET ob.tender_id = c.source_tender_id
 WHERE ob.tender_id IS NULL
   AND c.source_tender_id IS NOT NULL;

UPDATE tenders t
  JOIN (SELECT tender_id, MIN(id) AS ob_id
          FROM order_book
         WHERE tender_id IS NOT NULL AND deleted_at IS NULL AND project_id IS NOT NULL AND project_id <> ''
         GROUP BY tender_id) first_ob ON first_ob.tender_id = t.id
  JOIN order_book ob ON ob.id = first_ob.ob_id
   SET t.project_id = ob.project_id
 WHERE t.project_id IS NULL OR t.project_id = '';
