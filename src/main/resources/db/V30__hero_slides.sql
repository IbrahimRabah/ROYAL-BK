/* =====================================================================
   ROYAL - V30: the home page hero slider, managed from the admin

     hero_slide     one picture of the slider at the top of the home page: a wide image (and an optional
                    phone one), the text read aloud / shown when the image fails (Arabic and English), an
                    optional link, a schedule, an on/off switch and a position. The storefront shows the
                    slides that are on, inside their dates and have an image, in position order; with none,
                    it falls back to the built-in picture.

   Re-runnable: the table is created only when it is missing. One transaction.
   Apply with:  sqlcmd -d <database> -f 65001 -b -i V30__hero_slides.sql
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

    IF OBJECT_ID('dbo.hero_slide', 'U') IS NULL
    BEGIN
        CREATE TABLE dbo.hero_slide (
            id                BIGINT IDENTITY(1,1) NOT NULL,
            title_ar          NVARCHAR(150)   NOT NULL,
            title_en          NVARCHAR(150)   NULL,
            link_url          VARCHAR(500)    NULL,
            image_key         VARCHAR(500)    NULL,
            image_mobile_key  VARCHAR(500)    NULL,
            starts_at         DATETIMEOFFSET  NULL,
            ends_at           DATETIMEOFFSET  NULL,
            active            BIT             NOT NULL CONSTRAINT df_hero_active DEFAULT 1,
            position          INT             NOT NULL CONSTRAINT df_hero_position DEFAULT 0,
            created_by        BIGINT          NULL,
            created_at        DATETIMEOFFSET  NOT NULL,
            updated_at        DATETIMEOFFSET  NOT NULL,
            CONSTRAINT pk_hero_slide PRIMARY KEY (id),
            CONSTRAINT ck_hero_title CHECK (LTRIM(RTRIM(title_ar)) <> N''),
            CONSTRAINT ck_hero_window CHECK (starts_at IS NULL OR ends_at IS NULL OR ends_at > starts_at)
        );
        CREATE INDEX ix_hero_active ON dbo.hero_slide (active, position);
    END;

    COMMIT TRANSACTION;
END TRY
BEGIN CATCH
    IF @@TRANCOUNT > 0 ROLLBACK TRANSACTION;
    THROW;
END CATCH;
GO
