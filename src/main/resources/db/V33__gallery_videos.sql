/* =====================================================================
   ROYAL - V33: «معرضنا», a page of videos uploaded from the admin

     gallery_video  one video of the showroom page: the video file (MP4, MOV or WebM, up to 200 MB), an
                    optional cover picture shown before it plays, a title and a short text (Arabic and
                    English), an on/off switch and a position. The page shows the videos that are on and
                    have a file, in position order.

   Re-runnable: the table is created only when it is missing. One transaction.
   Apply with:  sqlcmd -d <database> -f 65001 -b -i V33__gallery_videos.sql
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

    IF OBJECT_ID('dbo.gallery_video', 'U') IS NULL
    BEGIN
        CREATE TABLE dbo.gallery_video (
            id                BIGINT IDENTITY(1,1) NOT NULL,
            title_ar          NVARCHAR(150)   NOT NULL,
            title_en          NVARCHAR(150)   NULL,
            description_ar    NVARCHAR(500)   NULL,
            description_en    NVARCHAR(500)   NULL,
            video_key         VARCHAR(500)    NULL,
            poster_key        VARCHAR(500)    NULL,
            active            BIT             NOT NULL CONSTRAINT df_gallery_video_active DEFAULT 1,
            position          INT             NOT NULL CONSTRAINT df_gallery_video_position DEFAULT 0,
            created_by        BIGINT          NULL,
            created_at        DATETIMEOFFSET  NOT NULL,
            updated_at        DATETIMEOFFSET  NOT NULL,
            CONSTRAINT pk_gallery_video PRIMARY KEY (id),
            CONSTRAINT ck_gallery_video_title CHECK (LTRIM(RTRIM(title_ar)) <> N'')
        );
        CREATE INDEX ix_gallery_video_active ON dbo.gallery_video (active, position);
        PRINT 'gallery_video created';
    END
    ELSE
        PRINT 'gallery_video already there';

    COMMIT TRANSACTION;
END TRY
BEGIN CATCH
    IF @@TRANCOUNT > 0 ROLLBACK TRANSACTION;
    THROW;
END CATCH;
GO
