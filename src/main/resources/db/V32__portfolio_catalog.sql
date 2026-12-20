/* =====================================================================
   ROYAL - V32: a PDF catalogue on a portfolio work (الأعمال المعمارية)

   portfolio_item.catalog_url  : storage key of the PDF (under portfolio-catalogs/), NULL when none.
   portfolio_item.catalog_name : the file name shown on the download button, e.g. «كتالوج البوابات.pdf».
   Uploaded and removed from the admin, on the work's page; visitors download it from the work's page.

   Re-runnable. Apply with:  sqlcmd -d royal -f 65001 -b -i V32__portfolio_catalog.sql
   ===================================================================== */

SET XACT_ABORT ON;
SET NOCOUNT ON;

IF COL_LENGTH('dbo.portfolio_item', 'catalog_url') IS NULL
BEGIN
    ALTER TABLE dbo.portfolio_item ADD catalog_url NVARCHAR(400) NULL;
    PRINT 'portfolio_item.catalog_url added';
END
ELSE
    PRINT 'portfolio_item.catalog_url already there';

IF COL_LENGTH('dbo.portfolio_item', 'catalog_name') IS NULL
BEGIN
    ALTER TABLE dbo.portfolio_item ADD catalog_name NVARCHAR(200) NULL;
    PRINT 'portfolio_item.catalog_name added';
END
ELSE
    PRINT 'portfolio_item.catalog_name already there';
