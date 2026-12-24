/* =====================================================================
   ROYAL - V34: the two department banners managed from the admin, and photos, optional titles and a linked
   category on «معرضنا»

     department_banner  one row per department (FURNITURE, ARCHITECTURAL). Every other column is optional: an
                        empty one means the storefront shows its built-in picture or words.
     gallery_video      title_ar becomes optional (its check goes); image_key holds a photo, for an entry that
                        is a photo instead of a video; category_id links the entry to a shop or portfolio
                        category (emptied, not deleted, if the category ever goes).

   Needs V33. Re-runnable: every step checks first. One transaction.
   Apply with:  sqlcmd -d <database> -f 65001 -b -i V34__department_banners_and_gallery_photos.sql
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

    IF OBJECT_ID('dbo.department_banner', 'U') IS NULL
    BEGIN
        CREATE TABLE dbo.department_banner (
            department        VARCHAR(20)     NOT NULL,
            title_ar          NVARCHAR(100)   NULL,
            title_en          NVARCHAR(100)   NULL,
            subtitle_ar       NVARCHAR(200)   NULL,
            subtitle_en       NVARCHAR(200)   NULL,
            button_ar         NVARCHAR(40)    NULL,
            button_en         NVARCHAR(40)    NULL,
            image_key         VARCHAR(500)    NULL,
            image_mobile_key  VARCHAR(500)    NULL,
            created_at        DATETIMEOFFSET  NOT NULL,
            updated_at        DATETIMEOFFSET  NOT NULL,
            CONSTRAINT pk_department_banner PRIMARY KEY (department),
            CONSTRAINT ck_department_banner CHECK (department IN ('FURNITURE', 'ARCHITECTURAL'))
        );
        INSERT INTO dbo.department_banner (department, created_at, updated_at)
        VALUES ('FURNITURE', SYSDATETIMEOFFSET(), SYSDATETIMEOFFSET()),
               ('ARCHITECTURAL', SYSDATETIMEOFFSET(), SYSDATETIMEOFFSET());
        PRINT 'department_banner created';
    END
    ELSE
        PRINT 'department_banner already there';

    IF OBJECT_ID('dbo.ck_gallery_video_title', 'C') IS NOT NULL
        ALTER TABLE dbo.gallery_video DROP CONSTRAINT ck_gallery_video_title;

    ALTER TABLE dbo.gallery_video ALTER COLUMN title_ar NVARCHAR(150) NULL;

    IF COL_LENGTH('dbo.gallery_video', 'image_key') IS NULL
        ALTER TABLE dbo.gallery_video ADD image_key VARCHAR(500) NULL;

    IF COL_LENGTH('dbo.gallery_video', 'category_id') IS NULL
        ALTER TABLE dbo.gallery_video ADD category_id BIGINT NULL
            CONSTRAINT fk_gallery_video_category REFERENCES dbo.category (id) ON DELETE SET NULL;

    PRINT 'gallery_video: photos, optional title and category ready';

    COMMIT TRANSACTION;
END TRY
BEGIN CATCH
    IF @@TRANCOUNT > 0 ROLLBACK TRANSACTION;
    THROW;
END CATCH;
GO
