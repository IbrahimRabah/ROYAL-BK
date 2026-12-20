package com.velora.api.catalog.importer.service;

import com.velora.api.catalog.importer.service.ImportTemplate.Column;
import com.velora.api.catalog.importer.service.ImportTemplate.Sheet;
import com.velora.api.common.exception.BusinessException;
import com.velora.api.common.exception.ErrorCode;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import org.apache.poi.ss.usermodel.Cell;
import org.apache.poi.ss.usermodel.CellType;
import org.apache.poi.ss.usermodel.DataFormatter;
import org.apache.poi.ss.usermodel.DateUtil;
import org.apache.poi.ss.usermodel.FormulaError;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.Workbook;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.springframework.stereotype.Component;

/**
 * Reads an uploaded workbook and lets through ONLY a file shaped like the downloaded template.
 *
 * <p>The template is the furniture workbook itself: the main sheet and the «SEO» sheet, each with its
 * header row. The main sheet may have any name (the template calls it «كرسي البار»): it is the first sheet
 * whose header row matches the template's main columns. Both header rows have to match {@link ImportTemplate}, cell for cell and in
 * order. A renamed, moved, missing or extra column fails the whole file with
 * {@link ErrorCode#IMPORT_TEMPLATE_MISMATCH} and a message naming each difference. Nothing is guessed
 * or repaired. Any other sheet in the workbook (the English mirror, the dropdown lists, review notes)
 * is not looked at.
 *
 * <p>One product is one row of the main sheet, joined to its row of the SEO sheet by SKU. The result
 * keeps the cell texts by column key, with the fallbacks already applied (see {@link #FALLBACKS}).
 */
@Component
public class ImportSheetReader {

    /** What the reader returns for one product row: the cell texts by column key. */
    public record RawRow(int rowNo, Integer seoRowNo, Map<String, String> values) {

        public String get(String key) {
            return values.get(key);
        }
    }

    /** Set on a row whose SKU has no row in the SEO sheet, which holds the category and the slug. */
    public static final String SEO_MISSING = "seo_missing";

    /** {@link #readForUpdate} only: set on a row whose SKU has more than one filled row in the SEO sheet. */
    static final String SEO_DUPLICATE = "seo_duplicate";

    /** {@link #readForUpdate} only: the text of the main sheet's «اسم المنتج», which the import ignores. */
    static final String PRODUCT_LABEL = "product_label";
    static final int PRODUCT_LABEL_INDEX = 1;

    /**
     * Where a value comes from when its own column is empty, in order. The sheet repeats several values
     * (titles and descriptions sit in both sheets, the price in three columns), and which one is filled
     * depends on how the workbook was worked on.
     */
    private static final Map<String, List<String>> FALLBACKS = Map.of(
            "name_ar", List.of("name_ar_seo"),
            "name_en", List.of("name_en_seo"),
            "desc_ar", List.of("desc_ar_seo"),
            "desc_en", List.of("desc_en_seo", "desc_en_alt"),
            "price", List.of("price_seo", "price_ag"));

    private static final int MAX_PROBLEMS_SHOWN = 8;
    private static final byte[] ZIP_MAGIC = {'P', 'K', 3, 4};

    private final DataFormatter formatter = new DataFormatter();

    /** How the rows of the two checked sheets are put together. */
    private interface RowsReader {
        List<RawRow> read(org.apache.poi.ss.usermodel.Sheet main, org.apache.poi.ss.usermodel.Sheet seo,
                          int mainWidth);
    }

    public List<RawRow> read(byte[] content) {
        return read(content, this::readRows);
    }

    /**
     * The same file, read to update products instead of creating them: a SKU may be in either sheet alone, and
     * the cell texts are exactly what each column holds. The fallbacks are NOT applied, so the caller can tell
     * which of the repeated columns was filled (see {@link #applyFallbacks}). A row that is only in the SEO
     * sheet has {@code rowNo} 0.
     */
    public List<RawRow> readForUpdate(byte[] content) {
        return read(content, this::readUpdateRows);
    }

    private List<RawRow> read(byte[] content, RowsReader rows) {
        if (content == null || content.length == 0) {
            throw new BusinessException(ErrorCode.FILE_REQUIRED);
        }
        if (!startsWithZipMagic(content)) {
            throw new BusinessException(ErrorCode.UNSUPPORTED_FILE_TYPE,
                    "Only .xlsx files made from the product import template are accepted");
        }

        try (Workbook workbook = new XSSFWorkbook(new ByteArrayInputStream(content))) {
            org.apache.poi.ss.usermodel.Sheet seo = workbook.getSheet(ImportTemplate.SHEET_SEO);
            if (seo == null) {
                throw mismatch("The sheet «" + ImportTemplate.SHEET_SEO + "» is missing");
            }
            org.apache.poi.ss.usermodel.Sheet main = findMainSheet(workbook, seo);
            int mainWidth = checkHeader(main, Sheet.MAIN);
            checkHeader(seo, Sheet.SEO);
            return rows.read(main, seo, mainWidth);
        } catch (IOException | RuntimeException e) {
            if (e instanceof BusinessException be) {
                throw be;
            }
            throw new BusinessException(ErrorCode.UNSUPPORTED_FILE_TYPE,
                    "The file could not be read as an Excel workbook (.xlsx)");
        }
    }

    // ----------------------------------------------------------------------- header

    /**
     * The main sheet is found by its header row, not its name: the template calls it «كرسي البار», but a
     * workbook of mirrors or desks may name it after its own products. The first sheet (other than «SEO»)
     * whose header row matches the template is the main sheet. When none matches, the error describes the
     * sheet that was most likely meant: the one still named «كرسي البار», else the first sheet.
     */
    private org.apache.poi.ss.usermodel.Sheet findMainSheet(Workbook workbook,
                                                           org.apache.poi.ss.usermodel.Sheet seo) {
        org.apache.poi.ss.usermodel.Sheet first = null;
        for (org.apache.poi.ss.usermodel.Sheet sheet : workbook) {
            if (sheet == seo) {
                continue;
            }
            if (first == null) {
                first = sheet;
            }
            if (headerProblems(sheet, Sheet.MAIN).problems().isEmpty()) {
                return sheet;
            }
        }
        org.apache.poi.ss.usermodel.Sheet named = workbook.getSheet(ImportTemplate.SHEET_MAIN);
        if (named == null && first == null) {
            throw mismatch("The products sheet (the one with the template's main columns) is missing");
        }
        return named != null ? named : first;
    }

    private record HeaderCheck(int width, List<String> problems) {
    }

    /**
     * Checks the header row and returns how many columns the sheet carries: the template's own, plus those of
     * its optional columns that the sheet has (a workbook without them is valid).
     */
    private int checkHeader(org.apache.poi.ss.usermodel.Sheet sheet, Sheet which) {
        HeaderCheck check = headerProblems(sheet, which);
        List<String> problems = check.problems();
        if (!problems.isEmpty()) {
            String shown = String.join("; ", problems.subList(0, Math.min(problems.size(), MAX_PROBLEMS_SHOWN)));
            String more = problems.size() > MAX_PROBLEMS_SHOWN
                    ? " (and " + (problems.size() - MAX_PROBLEMS_SHOWN) + " more)" : "";
            throw mismatch("In the sheet «" + sheet.getSheetName() + "» the header row differs from the "
                    + "template: " + shown + more);
        }
        return check.width();
    }

    private HeaderCheck headerProblems(org.apache.poi.ss.usermodel.Sheet sheet, Sheet which) {
        String[] core = ImportTemplate.headers(which);
        String[] optional = ImportTemplate.optionalHeaders(which);
        Row header = sheet.getRow(0);
        List<String> problems = new ArrayList<>();

        int found = header == null ? 0 : Math.max(header.getLastCellNum(), 0);

        // An optional column is accepted only as a prefix: how many of them the sheet carries.
        int optionalPresent = 0;
        while (optionalPresent < optional.length && core.length + optionalPresent < found
                && !text(header.getCell(core.length + optionalPresent)).isEmpty()) {
            optionalPresent++;
        }
        String[] expected = new String[core.length + optionalPresent];
        System.arraycopy(core, 0, expected, 0, core.length);
        System.arraycopy(optional, 0, expected, core.length, optionalPresent);
        int width = Math.max(expected.length, found);

        for (int i = 0; i < width; i++) {
            String want = i < expected.length ? ImportTemplate.normalizeHeader(expected[i]) : "";
            String got = header == null ? "" : ImportTemplate.normalizeHeader(text(header.getCell(i)));
            if (want.equals(got)) {
                continue;
            }
            String letter = ImportTemplate.columnLetter(i);
            if (got.isEmpty()) {
                problems.add("column " + letter + " is empty, expected «" + want + "»");
            } else if (want.isEmpty()) {
                problems.add("column " + letter + " «" + got + "» is not part of the template");
            } else {
                problems.add("column " + letter + " is «" + got + "», expected «" + want + "»");
            }
        }
        return new HeaderCheck(expected.length, problems);
    }

    // ------------------------------------------------------------------------- rows

    private List<RawRow> readRows(org.apache.poi.ss.usermodel.Sheet main, org.apache.poi.ss.usermodel.Sheet seo,
                                  int mainWidth) {
        Map<String, Row> seoBySku = new HashMap<>();
        for (int r = 1; r <= seo.getLastRowNum(); r++) {
            Row row = seo.getRow(r);
            String sku = row == null ? "" : text(row.getCell(ImportTemplate.SEO_SKU_INDEX));
            if (!sku.isEmpty()) {
                seoBySku.putIfAbsent(sku.toUpperCase(Locale.ROOT), row);
            }
        }

        List<Column> mainColumns = ImportTemplate.columns(Sheet.MAIN);
        List<Column> seoColumns = ImportTemplate.columns(Sheet.SEO);
        List<RawRow> rows = new ArrayList<>();

        for (int r = 1; r <= main.getLastRowNum(); r++) {
            Row row = main.getRow(r);
            if (row == null || isBlank(row, mainWidth)) {
                continue;
            }
            Map<String, String> values = new LinkedHashMap<>();
            for (Column c : mainColumns) {
                // An optional column the workbook does not carry is read as empty, never from stray cells.
                values.put(c.key(), c.index() < mainWidth ? text(row.getCell(c.index())) : "");
            }

            String sku = values.get("sku").toUpperCase(Locale.ROOT);
            Row seoRow = sku.isEmpty() ? null : seoBySku.get(sku);
            for (Column c : seoColumns) {
                values.put(c.key(), seoRow == null ? "" : text(seoRow.getCell(c.index())));
            }
            if (seoRow == null) {
                values.put(SEO_MISSING, "1");
            }
            applyFallbacks(values);

            if (rows.size() >= ImportTemplate.MAX_ROWS) {
                throw new BusinessException(ErrorCode.IMPORT_TOO_MANY_ROWS,
                        "One import accepts at most " + ImportTemplate.MAX_ROWS + " products");
            }
            rows.add(new RawRow(r + 1, seoRow == null ? null : seoRow.getRowNum() + 1, values));
        }

        if (rows.isEmpty()) {
            throw new BusinessException(ErrorCode.IMPORT_EMPTY);
        }
        return rows;
    }

    private List<RawRow> readUpdateRows(org.apache.poi.ss.usermodel.Sheet main,
                                        org.apache.poi.ss.usermodel.Sheet seo, int mainWidth) {
        // The SEO rows with something in a column that is read; a bare SKU there says nothing.
        List<Column> seoColumns = ImportTemplate.columns(Sheet.SEO);
        Map<String, Row> seoBySku = new LinkedHashMap<>();
        Set<String> seoDuplicates = new HashSet<>();
        List<Row> seoWithoutSku = new ArrayList<>();
        for (int r = 1; r <= seo.getLastRowNum(); r++) {
            Row row = seo.getRow(r);
            if (row == null || seoColumns.stream().allMatch(c -> text(row.getCell(c.index())).isEmpty())) {
                continue;
            }
            String sku = text(row.getCell(ImportTemplate.SEO_SKU_INDEX)).toUpperCase(Locale.ROOT);
            if (sku.isEmpty()) {
                seoWithoutSku.add(row);
            } else if (seoBySku.putIfAbsent(sku, row) != null) {
                seoDuplicates.add(sku);
            }
        }

        List<RawRow> rows = new ArrayList<>();
        Set<String> inMain = new HashSet<>();
        for (int r = 1; r <= main.getLastRowNum(); r++) {
            Row row = main.getRow(r);
            if (row == null || isBlank(row, mainWidth)) {
                continue;
            }
            String sku = text(row.getCell(ImportTemplate.column("sku").index())).toUpperCase(Locale.ROOT);
            inMain.add(sku);
            rows.add(updateRow(row, r + 1, sku.isEmpty() ? null : seoBySku.get(sku), sku, mainWidth));
        }
        seoBySku.forEach((sku, row) -> {
            if (!inMain.contains(sku)) {
                rows.add(updateRow(null, 0, row, sku, mainWidth));
            }
        });
        seoWithoutSku.forEach(row -> rows.add(updateRow(null, 0, row, "", mainWidth)));

        rows.stream().filter(r -> seoDuplicates.contains(r.get("sku")))
                .forEach(r -> r.values().put(SEO_DUPLICATE, "1"));
        if (rows.stream().filter(ImportSheetReader::hasValues).count() > ImportTemplate.MAX_ROWS) {
            throw new BusinessException(ErrorCode.IMPORT_TOO_MANY_ROWS,
                    "One file updates at most " + ImportTemplate.MAX_ROWS + " products");
        }
        if (rows.isEmpty()) {
            throw new BusinessException(ErrorCode.IMPORT_EMPTY);
        }
        return rows;
    }

    private RawRow updateRow(Row mainRow, int rowNo, Row seoRow, String sku, int mainWidth) {
        Map<String, String> values = new LinkedHashMap<>();
        for (Column c : ImportTemplate.columns(Sheet.MAIN)) {
            values.put(c.key(), mainRow != null && c.index() < mainWidth ? text(mainRow.getCell(c.index())) : "");
        }
        for (Column c : ImportTemplate.columns(Sheet.SEO)) {
            values.put(c.key(), seoRow == null ? "" : text(seoRow.getCell(c.index())));
        }
        values.put("sku", sku);
        values.put(PRODUCT_LABEL, mainRow == null ? "" : text(mainRow.getCell(PRODUCT_LABEL_INDEX)));
        return new RawRow(rowNo, seoRow == null ? null : seoRow.getRowNum() + 1, values);
    }

    /** Whether a row read by {@link #readForUpdate} carries anything besides its SKU. */
    static boolean hasValues(RawRow row) {
        return ImportTemplate.COLUMNS.stream()
                .anyMatch(c -> !"sku".equals(c.key()) && !row.values().getOrDefault(c.key(), "").isEmpty());
    }

    /** The columns a value may be written in, its own first. */
    static List<String> sourcesOf(String key) {
        List<String> all = new ArrayList<>(List.of(key));
        all.addAll(FALLBACKS.getOrDefault(key, List.of()));
        return all;
    }

    /** Fills the empty values that have another column, and says which column each of those came from. */
    static Map<String, String> applyFallbacks(Map<String, String> values) {
        Map<String, String> used = new HashMap<>();
        FALLBACKS.forEach((key, sources) -> {
            if (!values.getOrDefault(key, "").isEmpty()) {
                return;
            }
            for (String source : sources) {
                String v = values.getOrDefault(source, "");
                if (!v.isEmpty()) {
                    values.put(key, v);
                    used.put(key, source);
                    return;
                }
            }
        });
        return used;
    }

    private boolean isBlank(Row row, int width) {
        for (int c = 0; c < width; c++) {
            if (!text(row.getCell(c)).isEmpty()) {
                return false;
            }
        }
        return true;
    }

    /** A cell as the person sees it: trimmed text, numbers without a trailing ".0". */
    private String text(Cell cell) {
        if (cell == null) {
            return "";
        }
        CellType type = cell.getCellType() == CellType.FORMULA
                ? cell.getCachedFormulaResultType() : cell.getCellType();
        String value = switch (type) {
            case STRING -> cell.getStringCellValue();
            case NUMERIC -> DateUtil.isCellDateFormatted(cell)
                    ? formatter.formatCellValue(cell)
                    : BigDecimal.valueOf(cell.getNumericCellValue()).stripTrailingZeros().toPlainString();
            case BOOLEAN -> String.valueOf(cell.getBooleanCellValue());
            case ERROR -> FormulaError.forInt(cell.getErrorCellValue()).getString();
            default -> "";
        };
        return value == null ? "" : value.replace(' ', ' ').trim();
    }

    // ---------------------------------------------------------------------- helpers

    private BusinessException mismatch(String detail) {
        return new BusinessException(ErrorCode.IMPORT_TEMPLATE_MISMATCH,
                ErrorCode.IMPORT_TEMPLATE_MISMATCH.getDefaultMessage() + ". " + detail);
    }

    private static boolean startsWithZipMagic(byte[] content) {
        if (content.length < ZIP_MAGIC.length) {
            return false;
        }
        for (int i = 0; i < ZIP_MAGIC.length; i++) {
            if (content[i] != ZIP_MAGIC[i]) {
                return false;
            }
        }
        return true;
    }
}
