/* =====================================================================
   ROYAL - V31: choose which specification shows on the product card

   attribute.show_on_card: when 1, the product cards (shop, categories, home page) show this
   attribute's value under the product name, like "المقاس: 200×180 سم". If a product has
   values for several such attributes, the card shows the first by display_order. Set from
   the admin, on the attribute's page. Starts at 0 for every attribute, so nothing changes
   on the cards until someone ticks one.

   Re-runnable. Apply with:  sqlcmd -d royal -f 65001 -b -i V31__attribute_show_on_card.sql
   ===================================================================== */

SET XACT_ABORT ON;
SET NOCOUNT ON;

IF COL_LENGTH('dbo.attribute', 'show_on_card') IS NULL
BEGIN
    ALTER TABLE dbo.attribute
        ADD show_on_card BIT NOT NULL CONSTRAINT df_attribute_show_on_card DEFAULT 0;
    PRINT 'attribute.show_on_card added';
END
ELSE
    PRINT 'attribute.show_on_card already there';
