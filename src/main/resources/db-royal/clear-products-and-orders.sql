/* =====================================================================
   ROYAL - clear-products-and-orders.sql

   *** DELETES EVERY PRODUCT, ORDER AND INVOICE. KEEPS ACCOUNTS AND CATEGORIES. ***
   *** TAKE A BACKUP FIRST AND STOP THE APPLICATION. ***
     BACKUP DATABASE royal TO DISK = N'<path>\royal_before_clear.bak' WITH COPY_ONLY, INIT, CHECKSUM;
     RESTORE VERIFYONLY FROM DISK = N'<path>\royal_before_clear.bak';

   Only for test data, before the store has real customers: it deletes issued invoices, and
   invoices are immutable once the store is live (corrections are credit notes).

   WHY
     After the go-live wipe the owner tested the bulk upload and placed a test order on the
     server. This removes that, and only that.

   WHAT IT DELETES
     - Orders and everything hanging off them: invoices, credit notes, COD settlements,
       payments, refunds, returns, shipments, status history, notifications, reservations,
       carts, custom requests (they can point at an order or a product).
     - Every product: variants, translations, images, attribute values, stock (inventory and
       the stock_movement ledger), back-in-stock subscriptions, reviews.
     - Bulk-import batches and their rows.
     - FAQs written for a single product (scope PRODUCT), and promotions aimed at a single
       product: their product no longer exists. An announcement linked to such a promotion
       stays, unlinked.
     - invoice_sequence and custom_order_request_sequence go back to 0.

   WHAT IT KEEPS
     Every user account, role and address; categories and sub-categories with their
     attributes; brands; shipping; store profile; SEO pages; general and category FAQs;
     promotions for ALL or for a category; announcements; portfolio; home-page slides;
     the audit log.

   FILES ARE NOT DELETED. SQL cannot touch the disk; the end of the run lists the folders.

   PREVIEW FIRST. Nothing is saved unless APPLY is 1:
     Preview (shows the counts, then rolls everything back):
       sqlcmd -S localhost,1433 -U sa -d royal -f 65001 -b -v APPLY=0 -i clear-products-and-orders.sql
     Apply (app stopped, backup taken):
       sqlcmd -S localhost,1433 -U sa -d royal -f 65001 -b -v APPLY=1 -i clear-products-and-orders.sql

   SAFETY
     - Refuses to run unless the connected database is exactly `royal`. Choose it with -d;
       this file has no USE statement and must never get one.
     - Everything after the one GO is a single batch, so the guard's THROW stops all of it.
     - One transaction; any error rolls everything back and nothing changes.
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

DECLARE @apply BIT = CASE WHEN N'$(APPLY)' = N'1' THEN 1 ELSE 0 END;

CREATE TABLE #counts (tbl SYSNAME NOT NULL PRIMARY KEY, before_n INT NOT NULL, after_n INT NULL);
/* A table variable survives a ROLLBACK, so the preview can still show what would be left. */
DECLARE @after TABLE (tbl SYSNAME NOT NULL PRIMARY KEY, n INT NOT NULL);

INSERT INTO #counts (tbl, before_n)
          SELECT N'app_user (kept)',      COUNT(*) FROM dbo.app_user
UNION ALL SELECT N'category (kept)',      COUNT(*) FROM dbo.category
UNION ALL SELECT N'product',              COUNT(*) FROM dbo.product
UNION ALL SELECT N'product_variant',      COUNT(*) FROM dbo.product_variant
UNION ALL SELECT N'product_image',        COUNT(*) FROM dbo.product_image
UNION ALL SELECT N'inventory',            COUNT(*) FROM dbo.inventory
UNION ALL SELECT N'stock_movement',       COUNT(*) FROM dbo.stock_movement
UNION ALL SELECT N'customer_order',       COUNT(*) FROM dbo.customer_order
UNION ALL SELECT N'order_item',           COUNT(*) FROM dbo.order_item
UNION ALL SELECT N'invoice',              COUNT(*) FROM dbo.invoice
UNION ALL SELECT N'credit_note',          COUNT(*) FROM dbo.credit_note
UNION ALL SELECT N'cod_remittance',       COUNT(*) FROM dbo.cod_remittance
UNION ALL SELECT N'return_request',       COUNT(*) FROM dbo.return_request
UNION ALL SELECT N'custom_order_request', COUNT(*) FROM dbo.custom_order_request
UNION ALL SELECT N'product_review',       COUNT(*) FROM dbo.product_review
UNION ALL SELECT N'cart',                 COUNT(*) FROM dbo.cart
UNION ALL SELECT N'import_batch',         COUNT(*) FROM dbo.import_batch
UNION ALL SELECT N'faq_item',             COUNT(*) FROM dbo.faq_item
UNION ALL SELECT N'promotion',            COUNT(*) FROM dbo.promotion;

BEGIN TRY
BEGIN TRANSACTION;

    /* 1. Order side, children before parents. */
    DELETE FROM dbo.product_review;                 -- references order_item and product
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

    /* 2. Products and everything that hangs off a variant. Categories stay. */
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

    /* 3. Things that pointed at a single product (no foreign key, so they would dangle). */
    DELETE FROM dbo.faq_item WHERE scope = 'PRODUCT';
    UPDATE dbo.announcement SET promotion_id = NULL
     WHERE promotion_id IN (SELECT id FROM dbo.promotion WHERE scope = 'PRODUCT');
    DELETE FROM dbo.promotion WHERE scope = 'PRODUCT';

    /* 4. Counters. */
    UPDATE dbo.invoice_sequence SET last_number = 0;
    UPDATE dbo.custom_order_request_sequence SET last_number = 0;

    /* 5. After counts. */
    INSERT INTO @after (tbl, n)
      SELECT x.t, x.n FROM (          SELECT N'app_user (kept)' t,     COUNT(*) n FROM dbo.app_user
            UNION ALL SELECT N'category (kept)',      COUNT(*) FROM dbo.category
            UNION ALL SELECT N'product',              COUNT(*) FROM dbo.product
            UNION ALL SELECT N'product_variant',      COUNT(*) FROM dbo.product_variant
            UNION ALL SELECT N'product_image',        COUNT(*) FROM dbo.product_image
            UNION ALL SELECT N'inventory',            COUNT(*) FROM dbo.inventory
            UNION ALL SELECT N'stock_movement',       COUNT(*) FROM dbo.stock_movement
            UNION ALL SELECT N'customer_order',       COUNT(*) FROM dbo.customer_order
            UNION ALL SELECT N'order_item',           COUNT(*) FROM dbo.order_item
            UNION ALL SELECT N'invoice',              COUNT(*) FROM dbo.invoice
            UNION ALL SELECT N'credit_note',          COUNT(*) FROM dbo.credit_note
            UNION ALL SELECT N'cod_remittance',       COUNT(*) FROM dbo.cod_remittance
            UNION ALL SELECT N'return_request',       COUNT(*) FROM dbo.return_request
            UNION ALL SELECT N'custom_order_request', COUNT(*) FROM dbo.custom_order_request
            UNION ALL SELECT N'product_review',       COUNT(*) FROM dbo.product_review
            UNION ALL SELECT N'cart',                 COUNT(*) FROM dbo.cart
            UNION ALL SELECT N'import_batch',         COUNT(*) FROM dbo.import_batch
            UNION ALL SELECT N'faq_item',             COUNT(*) FROM dbo.faq_item
            UNION ALL SELECT N'promotion',            COUNT(*) FROM dbo.promotion) x;

    IF @apply = 1 COMMIT TRANSACTION; ELSE ROLLBACK TRANSACTION;
END TRY
BEGIN CATCH
    IF @@TRANCOUNT > 0 ROLLBACK TRANSACTION;
    PRINT N'CLEAR FAILED - everything was rolled back, nothing changed.';
    THROW;
END CATCH;

UPDATE c SET after_n = a.n FROM #counts c JOIN @after a ON a.tbl = c.tbl COLLATE DATABASE_DEFAULT;

SELECT tbl AS [table], before_n AS [before], after_n AS [after] FROM #counts ORDER BY tbl;

IF @apply = 0
BEGIN
    PRINT N'';
    PRINT N'PREVIEW ONLY - nothing was changed. The [after] column shows what APPLY=1 would leave.';
END
ELSE
BEGIN
    PRINT N'';
    PRINT N'DONE. Now delete by hand the CONTENTS of these folders in the storage root';
    PRINT N'(storage.local-path in application.yml):';
    PRINT N'  products/  invoices/  custom-requests/';
    PRINT N'Do NOT touch categories/, portfolio/, hero/ or the promotion banners - they are still in use.';
    PRINT N'Then start the application.';
END
