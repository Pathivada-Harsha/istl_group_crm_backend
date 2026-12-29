-- Performance Security / PBG on won tenders, and the tender -> order book -> project link.
-- DEV (MySQL 8) ONLY. For prod (MariaDB) run tender_performance_security_mariadb.sql instead.
-- Idempotent: safe to run more than once.

-- 1. The securities themselves (several per tender). file_data holds the scan.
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

-- 2. order_book.tender_id — which won tender an order came from.
DROP PROCEDURE IF EXISTS add_ob_tender_id;
DELIMITER //
CREATE PROCEDURE add_ob_tender_id()
BEGIN
  IF NOT EXISTS (SELECT 1 FROM information_schema.columns
                 WHERE table_schema = DATABASE() AND table_name = 'order_book' AND column_name = 'tender_id') THEN
    ALTER TABLE order_book ADD COLUMN tender_id BIGINT NULL;
  END IF;
  IF NOT EXISTS (SELECT 1 FROM information_schema.statistics
                 WHERE table_schema = DATABASE() AND table_name = 'order_book' AND index_name = 'idx_ob_tender_id') THEN
    ALTER TABLE order_book ADD INDEX idx_ob_tender_id (tender_id);
  END IF;
END //
DELIMITER ;
CALL add_ob_tender_id();
DROP PROCEDURE add_ob_tender_id;

-- 3. Backfill existing orders: a won tender's client carries source_tender_id.
UPDATE order_book ob
  JOIN customers c ON c.id = ob.customer_id
   SET ob.tender_id = c.source_tender_id
 WHERE ob.tender_id IS NULL
   AND c.source_tender_id IS NOT NULL;

-- 4. Backfill tenders.project_id from the earliest live order of each tender.
UPDATE tenders t
  JOIN (SELECT tender_id, MIN(id) AS ob_id
          FROM order_book
         WHERE tender_id IS NOT NULL AND deleted_at IS NULL AND project_id IS NOT NULL AND project_id <> ''
         GROUP BY tender_id) first_ob ON first_ob.tender_id = t.id
  JOIN order_book ob ON ob.id = first_ob.ob_id
   SET t.project_id = ob.project_id
 WHERE t.project_id IS NULL OR t.project_id = '';
