/* =====================================================================
   ROYAL - V35: product labels made by staff («عروض الصيف», «اختيارنا»...), next to the two built-in strips
   (best sellers and new arrivals), which are untouched.

     product_label       the label: Arabic name, optional English name, colour, on/off, whether it is a strip on the
                         home page, whether it is a badge on the product card, and its place among the others.
     product_label_item  which products carry it. Deleting a label removes these rows and never a product.

   Needs V34. Re-runnable: every step checks first. One transaction.
   Apply with:  sqlcmd -d <database> -f 65001 -b -i V35__product_labels.sql
   Apply it BEFORE deploying the backend that uses it: Hibernate validates the schema at start-up.
   ===================================================================== */

SET QUOTED_IDENTIFIER ON;
SET ANSI_NULLS ON;
SET ANSI_WARNINGS ON;
SET ARITHABORT ON;
SET CONCAT_NULL_YIELDS_NULL ON;
SET NUMERIC_ROUNDABORT OFF;
SET XACT_ABORT ON;
GO

BEGIN TRY
    BEGIN TRANSACTION;

    IF OBJECT_ID('dbo.product_label', 'U') IS NULL
    BEGIN
        CREATE TABLE dbo.product_label (
            id             BIGINT IDENTITY(1,1) NOT NULL,
            name_ar        NVARCHAR(60)    NOT NULL,
            name_en        NVARCHAR(60)    NULL,
            theme          VARCHAR(20)     NOT NULL,
            is_active      BIT             NOT NULL CONSTRAINT df_product_label_active DEFAULT 1,
            show_on_home   BIT             NOT NULL CONSTRAINT df_product_label_home DEFAULT 1,
            show_as_badge  BIT             NOT NULL CONSTRAINT df_product_label_badge DEFAULT 1,
            position       INT             NOT NULL CONSTRAINT df_product_label_position DEFAULT 0,
            created_at     DATETIMEOFFSET  NOT NULL,
            updated_at     DATETIMEOFFSET  NOT NULL,
            CONSTRAINT pk_product_label PRIMARY KEY (id),
            CONSTRAINT ck_product_label_theme CHECK (theme IN ('GOLD', 'DARK', 'RED', 'GREEN', 'BLUE'))
        );
        PRINT 'product_label created';
    END
    ELSE
        PRINT 'product_label already there';

    IF OBJECT_ID('dbo.product_label_item', 'U') IS NULL
    BEGIN
        CREATE TABLE dbo.product_label_item (
            product_id  BIGINT NOT NULL,
            label_id    BIGINT NOT NULL,
            CONSTRAINT pk_product_label_item PRIMARY KEY (product_id, label_id),
            CONSTRAINT fk_product_label_item_product FOREIGN KEY (product_id) REFERENCES dbo.product (id) ON DELETE CASCADE,
            CONSTRAINT fk_product_label_item_label FOREIGN KEY (label_id) REFERENCES dbo.product_label (id) ON DELETE CASCADE
        );
        CREATE INDEX ix_product_label_item_label ON dbo.product_label_item (label_id, product_id);
        PRINT 'product_label_item created';
    END
    ELSE
        PRINT 'product_label_item already there';

    COMMIT TRANSACTION;
END TRY
BEGIN CATCH
    IF @@TRANCOUNT > 0 ROLLBACK TRANSACTION;
    THROW;
END CATCH;
GO
