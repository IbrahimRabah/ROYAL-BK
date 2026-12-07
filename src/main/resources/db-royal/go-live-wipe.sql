/* =====================================================================
   ROYAL - go-live-wipe.sql

   *** RUN ONCE, BEFORE GO-LIVE. DELETES EVERY PRODUCT, ORDER, INVOICE AND USER. ***
   *** TAKE A BACKUP FIRST AND STOP THE APPLICATION. ***
     BACKUP DATABASE royal TO DISK = N'<path>\royal_before_go_live_wipe.bak' WITH COPY_ONLY, INIT, CHECKSUM;
     RESTORE VERIFYONLY FROM DISK = N'<path>\royal_before_go_live_wipe.bak';

   Once the store has real customers this script must NEVER be run: it deletes issued invoices,
   and invoices are immutable (corrections are credit notes).

   WHY
     The shop owner tested the whole cycle (products, checkout, invoices, settlements, returns,
     custom requests, reviews) on this database. Before entering the real catalogue, all of that
     goes, so the dashboard, the invoice numbers and the stock start from zero.

   WHAT IT DELETES (everything in it is test data)
     - Orders and everything hanging off them: invoices, credit notes, COD settlements,
       payments, refunds, returns, shipments, status history, notifications, reservations.
     - Custom requests and their attachments.
     - Products: variants, translations, images, attribute values, stock (inventory and the
       whole stock_movement ledger), back-in-stock subscriptions, reviews, carts.
     - Bulk-import batches, promotions, announcements, FAQs, portfolio items and their images,
       URL redirects.
     - EVERY user account (customers, the old admin, the old SEO editor) with their addresses,
       tokens and OTP codes. Two new accounts are created at the end: one ADMIN, one SEO_EDITOR.
     - The whole audit log.
     - invoice_sequence and custom_order_request_sequence go back to 0.

   WHAT IT KEEPS
     Categories and sub-categories (both PRODUCT and PORTFOLIO scope) with their translations,
     attributes and category_attribute links, brands, governorates, cities, shipping zones and
     rates, store_profile, store_setting, seo_page, notification_template, roles and permissions.

   FILES ARE NOT DELETED. SQL cannot touch the disk. The script prints, at the end, the folders
   of the storage root whose CONTENTS to delete by hand.

   SAFETY
     - Refuses to run unless the connected database is exactly `royal`. Choose it with -d;
       this file has no USE statement and must never get one.
     - Everything after the one GO is a single batch, so the guard's THROW stops all of it.
     - One transaction; any error rolls everything back and nothing changes.

   Run (app stopped, backup taken):
     sqlcmd -S localhost,1433 -U sa -d royal -f 65001 -b -i src\main\resources\db-royal\go-live-wipe.sql
   ===================================================================== */

/* Filtered indexes need QUOTED_IDENTIFIER ON before the batch compiles; sqlcmd starts with it OFF. */
SET QUOTED_IDENTIFIER ON;
GO

SET NOCOUNT ON;
SET XACT_ABORT ON;
SET ANSI_NULLS ON;
SET ANSI_PADDING ON;
SET ANSI_WARNINGS ON;
SET ARITHABORT ON;
SET CONCAT_NULL_YIELDS_NULL ON;
SET NUMERIC_ROUNDABORT OFF;

DECLARE @guard NVARCHAR(400) = N'REFUSING TO RUN: connected database is [' + ISNULL(DB_NAME(), N'?')
    + N'], not [royal]. Nothing was changed.';
IF DB_NAME() <> N'royal' THROW 50001, @guard, 1;

/* The two accounts created at the end. Passwords are BCrypt strength 12 (same as the app's
   PasswordEncoder); the plain passwords were handed to the owner separately and are not in
   this repository. Change them after the first login if this file is ever shared. */
DECLARE @adminEmail NVARCHAR(255) = N'admin@royal-iron.com';
DECLARE @adminHash  VARCHAR(255)  = '$2a$12$AGZ35cMbLrjyFXA7tcBLEe3Vcia.ECeMWWmqQ.6Kcx9KFlU3KtXMK';
DECLARE @seoEmail   NVARCHAR(255) = N'seo@royal-iron.com';
DECLARE @seoHash    VARCHAR(255)  = '$2a$12$GlDce6efyNzc6JiKPZyJB./IREcbs542zp413UIAB4a1uUAQGvOXS';

IF NOT EXISTS (SELECT 1 FROM dbo.role WHERE code = 'ADMIN')
   OR NOT EXISTS (SELECT 1 FROM dbo.role WHERE code = 'SEO_EDITOR')
    THROW 50003, N'Role ADMIN or SEO_EDITOR is missing (SEO_EDITOR comes from V27). Nothing was changed.', 1;

CREATE TABLE #counts (tbl SYSNAME NOT NULL PRIMARY KEY, before_n INT NOT NULL, after_n INT NULL);

INSERT INTO #counts (tbl, before_n)
          SELECT N'category',            COUNT(*) FROM dbo.category
UNION ALL SELECT N'product',             COUNT(*) FROM dbo.product
UNION ALL SELECT N'product_variant',     COUNT(*) FROM dbo.product_variant
UNION ALL SELECT N'product_image',       COUNT(*) FROM dbo.product_image
UNION ALL SELECT N'inventory',           COUNT(*) FROM dbo.inventory
UNION ALL SELECT N'stock_movement',      COUNT(*) FROM dbo.stock_movement
UNION ALL SELECT N'customer_order',      COUNT(*) FROM dbo.customer_order
UNION ALL SELECT N'order_item',          COUNT(*) FROM dbo.order_item
UNION ALL SELECT N'invoice',             COUNT(*) FROM dbo.invoice
UNION ALL SELECT N'credit_note',         COUNT(*) FROM dbo.credit_note
UNION ALL SELECT N'cod_remittance',      COUNT(*) FROM dbo.cod_remittance
UNION ALL SELECT N'return_request',      COUNT(*) FROM dbo.return_request
UNION ALL SELECT N'refund',              COUNT(*) FROM dbo.refund
UNION ALL SELECT N'custom_order_request',COUNT(*) FROM dbo.custom_order_request
UNION ALL SELECT N'product_review',      COUNT(*) FROM dbo.product_review
UNION ALL SELECT N'cart',                COUNT(*) FROM dbo.cart
UNION ALL SELECT N'import_batch',        COUNT(*) FROM dbo.import_batch
UNION ALL SELECT N'promotion',           COUNT(*) FROM dbo.promotion
UNION ALL SELECT N'announcement',        COUNT(*) FROM dbo.announcement
UNION ALL SELECT N'faq_item',            COUNT(*) FROM dbo.faq_item
UNION ALL SELECT N'portfolio_item',      COUNT(*) FROM dbo.portfolio_item
UNION ALL SELECT N'app_user',            COUNT(*) FROM dbo.app_user
UNION ALL SELECT N'audit_log',           COUNT(*) FROM dbo.audit_log;

BEGIN TRY
BEGIN TRANSACTION;

    /* 1. Order side, children before parents. */
    DELETE FROM dbo.product_review;                 -- references order_item, product, app_user
    DELETE FROM dbo.cod_remittance_item;
    DELETE FROM dbo.cod_remittance;
    DELETE FROM dbo.credit_note;
    UPDATE dbo.invoice SET replaces_invoice_id = NULL WHERE replaces_invoice_id IS NOT NULL;
    DELETE FROM dbo.invoice;
    DELETE FROM dbo.notification_log;
    DELETE FROM dbo.return_item;
    DELETE FROM dbo.return_request;
    DELETE FROM dbo.refund;
    DELETE FROM dbo.payment_transaction;
    DELETE FROM dbo.shipment;
    DELETE FROM dbo.order_status_history;
    DELETE FROM dbo.stock_reservation;
    DELETE FROM dbo.order_item;
    DELETE FROM dbo.custom_order_request_attachment;
    DELETE FROM dbo.custom_order_request;
    DELETE FROM dbo.customer_order;
    DELETE FROM dbo.cart_item;
    DELETE FROM dbo.cart;
    DELETE FROM dbo.idempotency_key;

    /* 2. Catalogue: products and everything that hangs off a variant. Categories stay. */
    DELETE FROM dbo.back_in_stock_subscription;
    DELETE FROM dbo.stock_movement;
    DELETE FROM dbo.inventory;
    DELETE FROM dbo.product_image;
    DELETE FROM dbo.variant_attribute_value;
    DELETE FROM dbo.product_attribute_value;
    DELETE FROM dbo.product_translation;
    DELETE FROM dbo.product_variant;
    DELETE FROM dbo.product;
    DELETE FROM dbo.import_batch_row;
    DELETE FROM dbo.import_batch;

    /* 3. Marketing and content made during testing. seo_page (static page texts) stays. */
    DELETE FROM dbo.announcement;                   -- references promotion
    DELETE FROM dbo.promotion;
    DELETE FROM dbo.faq_item;
    DELETE FROM dbo.portfolio_image;
    DELETE FROM dbo.portfolio_item;                 -- portfolio categories stay
    DELETE FROM dbo.url_redirect;

    /* 4. Every user. */
    DELETE FROM dbo.otp_verification;
    DELETE FROM dbo.password_reset_token;
    DELETE FROM dbo.refresh_token;
    DELETE FROM dbo.customer_address;
    DELETE FROM dbo.user_role;
    DELETE FROM dbo.app_user;

    /* 5. Audit log and counters. */
    DELETE FROM dbo.audit_log;
    UPDATE dbo.invoice_sequence SET last_number = 0;
    UPDATE dbo.custom_order_request_sequence SET last_number = 0;

    /* 6. The two real staff accounts. is_staff = 1 keeps them out of the customer counts on
          the dashboard and the customers list (TeamService sets it the same way). */
    DECLARE @now DATETIMEOFFSET(3) = SYSDATETIMEOFFSET();
    DECLARE @adminId BIGINT, @seoId BIGINT;

    INSERT INTO dbo.app_user (email, phone_e164, password_hash, first_name, last_name,
                              email_verified_at, preferred_locale, status, is_staff, created_at, updated_at)
    VALUES (@adminEmail, NULL, @adminHash, N'إدارة', N'رويال آيرون', @now, 'ar', 'ACTIVE', 1, @now, @now);
    SET @adminId = SCOPE_IDENTITY();

    INSERT INTO dbo.app_user (email, phone_e164, password_hash, first_name, last_name,
                              email_verified_at, preferred_locale, status, is_staff, created_at, updated_at)
    VALUES (@seoEmail, NULL, @seoHash, N'محرر', N'SEO', @now, 'ar', 'ACTIVE', 1, @now, @now);
    SET @seoId = SCOPE_IDENTITY();

    INSERT INTO dbo.user_role (user_id, role_id)
    SELECT @adminId, id FROM dbo.role WHERE code = 'ADMIN'
    UNION ALL
    SELECT @seoId, id FROM dbo.role WHERE code = 'SEO_EDITOR';

    /* 7. After counts. */
    UPDATE c SET after_n = x.n
      FROM #counts c
      JOIN (          SELECT N'category' t,            COUNT(*) n FROM dbo.category
            UNION ALL SELECT N'product',             COUNT(*) FROM dbo.product
            UNION ALL SELECT N'product_variant',     COUNT(*) FROM dbo.product_variant
            UNION ALL SELECT N'product_image',       COUNT(*) FROM dbo.product_image
            UNION ALL SELECT N'inventory',           COUNT(*) FROM dbo.inventory
            UNION ALL SELECT N'stock_movement',      COUNT(*) FROM dbo.stock_movement
            UNION ALL SELECT N'customer_order',      COUNT(*) FROM dbo.customer_order
            UNION ALL SELECT N'order_item',          COUNT(*) FROM dbo.order_item
            UNION ALL SELECT N'invoice',             COUNT(*) FROM dbo.invoice
            UNION ALL SELECT N'credit_note',         COUNT(*) FROM dbo.credit_note
            UNION ALL SELECT N'cod_remittance',      COUNT(*) FROM dbo.cod_remittance
            UNION ALL SELECT N'return_request',      COUNT(*) FROM dbo.return_request
            UNION ALL SELECT N'refund',              COUNT(*) FROM dbo.refund
            UNION ALL SELECT N'custom_order_request',COUNT(*) FROM dbo.custom_order_request
            UNION ALL SELECT N'product_review',      COUNT(*) FROM dbo.product_review
            UNION ALL SELECT N'cart',                COUNT(*) FROM dbo.cart
            UNION ALL SELECT N'import_batch',        COUNT(*) FROM dbo.import_batch
            UNION ALL SELECT N'promotion',           COUNT(*) FROM dbo.promotion
            UNION ALL SELECT N'announcement',        COUNT(*) FROM dbo.announcement
            UNION ALL SELECT N'faq_item',            COUNT(*) FROM dbo.faq_item
            UNION ALL SELECT N'portfolio_item',      COUNT(*) FROM dbo.portfolio_item
            UNION ALL SELECT N'app_user',            COUNT(*) FROM dbo.app_user
            UNION ALL SELECT N'audit_log',           COUNT(*) FROM dbo.audit_log) x ON x.t = c.tbl;

COMMIT TRANSACTION;
END TRY
BEGIN CATCH
    IF @@TRANCOUNT > 0 ROLLBACK TRANSACTION;
    PRINT N'WIPE FAILED - everything was rolled back, nothing changed.';
    THROW;
END CATCH;

SELECT tbl AS [table], before_n AS [before], after_n AS [after] FROM #counts ORDER BY tbl;

SELECT u.id, u.email, u.is_staff, r.code AS role
  FROM dbo.app_user u JOIN dbo.user_role ur ON ur.user_id = u.id JOIN dbo.role r ON r.id = ur.role_id;

PRINT N'';
PRINT N'DONE. Now delete by hand the CONTENTS of these folders in the storage root';
PRINT N'(storage.local-path in application.yml):';
PRINT N'  products/  invoices/  custom-requests/  portfolio/';
PRINT N'and any promotion banner folder, if one exists.';
PRINT N'Do NOT touch categories/ - the category images are still in use.';
PRINT N'Then start the application (a restart also clears the in-memory rate limiter).';
