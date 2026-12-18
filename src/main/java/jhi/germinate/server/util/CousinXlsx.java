package jhi.germinate.server.util;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.zip.*;

/**
 * COUSIN: the import templates made when downloaded (images, groups), written as the XML of the .xlsx: the server only
 * has the reader of fastexcel. Sheets (visible or hidden), defined names (the lists of the drop-downs), a header style
 * (bold, white on green), a text style (columns kept as written, e.g. dates), two conditional formats (0: red, 1: yellow).
 */
public class CousinXlsx
{
	/** Styles of the cells: 1 the header, 2 text */
	public static final int STYLE_HEADER = 1;
	public static final int STYLE_TEXT   = 2;
	/** Conditional formats: 0 red (a value not found), 1 yellow (a value missing) */
	public static final int DXF_RED      = 0;
	public static final int DXF_YELLOW   = 1;

	public static class Sheet
	{
		final String  name;
		final boolean hidden;
		final String  xml;

		public Sheet(String name, boolean hidden, String xml)
		{
			this.name = name;
			this.hidden = hidden;
			this.xml = xml;
		}
	}

	/** A sheet to fill in: its header (styled), the widths of its columns, its text columns (0-based), the rest (autoFilter, conditional formats, validations) as XML */
	public static String inputSheet(String[] headers, int[] widths, Set<Integer> textColumns, boolean selected, String after)
	{
		StringBuilder sb = new StringBuilder("<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>"
			+ "<worksheet xmlns=\"http://schemas.openxmlformats.org/spreadsheetml/2006/main\" xmlns:r=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships\">"
			+ "<sheetViews><sheetView" + (selected ? " tabSelected=\"1\"" : "") + " workbookViewId=\"0\"><pane ySplit=\"1\" topLeftCell=\"A2\" activePane=\"bottomLeft\" state=\"frozen\"/><selection pane=\"bottomLeft\" activeCell=\"A2\" sqref=\"A2\"/></sheetView></sheetViews>"
			+ "<sheetFormatPr defaultRowHeight=\"15\"/><cols>");
		for (int i = 0; i < widths.length; i++)
		{
			sb.append("<col min=\"").append(i + 1).append("\" max=\"").append(i + 1).append("\" width=\"").append(widths[i]).append("\" customWidth=\"1\"");
			if (textColumns != null && textColumns.contains(i))
				sb.append(" style=\"").append(STYLE_TEXT).append("\"");
			sb.append("/>");
		}
		sb.append("</cols><sheetData><row r=\"1\" ht=\"22\" customHeight=\"1\">");
		for (int i = 0; i < headers.length; i++)
			sb.append("<c r=\"").append(column(i)).append("1\" s=\"").append(STYLE_HEADER).append("\" t=\"inlineStr\"><is><t>").append(xml(headers[i])).append("</t></is></c>");
		sb.append("</row></sheetData>").append(after).append("</worksheet>");
		return sb.toString();
	}

	/** A sheet of values: a header row, then the rows (empty values left out) */
	public static String listSheet(String[] headers, List<String[]> rows)
	{
		StringBuilder sb = new StringBuilder("<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>"
			+ "<worksheet xmlns=\"http://schemas.openxmlformats.org/spreadsheetml/2006/main\"><sheetData>");
		if (headers != null)
		{
			sb.append("<row r=\"1\">");
			for (int i = 0; i < headers.length; i++)
				cell(sb, i, 1, headers[i]);
			sb.append("</row>");
		}
		int offset = headers != null ? 2 : 1;
		for (int r = 0; r < rows.size(); r++)
		{
			sb.append("<row r=\"").append(r + offset).append("\">");
			String[] values = rows.get(r);
			for (int i = 0; i < values.length; i++)
			{
				if (values[i] != null && !values[i].isEmpty())
					cell(sb, i, r + offset, values[i]);
			}
			sb.append("</row>");
		}
		return sb.append("</sheetData></worksheet>").toString();
	}

	/** A sheet of data: its header (styled, frozen), the rows as text cells (kept as written when edited), columns as wide as their longest value (10 to 45) */
	public static String dataSheet(String[] headers, List<String[]> rows, boolean selected)
	{
		StringBuilder sb = new StringBuilder("<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>"
			+ "<worksheet xmlns=\"http://schemas.openxmlformats.org/spreadsheetml/2006/main\">"
			+ "<sheetViews><sheetView" + (selected ? " tabSelected=\"1\"" : "") + " workbookViewId=\"0\"><pane ySplit=\"1\" topLeftCell=\"A2\" activePane=\"bottomLeft\" state=\"frozen\"/><selection pane=\"bottomLeft\" activeCell=\"A2\" sqref=\"A2\"/></sheetView></sheetViews>"
			+ "<sheetFormatPr defaultRowHeight=\"15\"/><cols>");
		for (int i = 0; i < headers.length; i++)
		{
			int width = headers[i].length() + 3;
			for (String[] row : rows)
				width = Math.max(width, row[i] == null ? 0 : row[i].length() + 2);
			sb.append("<col min=\"").append(i + 1).append("\" max=\"").append(i + 1).append("\" width=\"").append(Math.max(10, Math.min(45, width)))
			  .append("\" customWidth=\"1\" style=\"").append(STYLE_TEXT).append("\"/>");
		}
		sb.append("</cols><sheetData><row r=\"1\" ht=\"22\" customHeight=\"1\">");
		for (int i = 0; i < headers.length; i++)
			cell(sb, i, 1, headers[i], STYLE_HEADER);
		sb.append("</row>");
		for (int r = 0; r < rows.size(); r++)
		{
			sb.append("<row r=\"").append(r + 2).append("\">");
			String[] values = rows.get(r);
			for (int i = 0; i < values.length; i++)
			{
				if (values[i] != null && !values[i].isEmpty())
					cell(sb, i, r + 2, values[i], STYLE_TEXT);
			}
			sb.append("</row>");
		}
		return sb.append("</sheetData></worksheet>").toString();
	}

	/** A conditional format of a range: red or yellow when the formula is true */
	public static String conditional(String range, int dxf, int priority, String formula)
	{
		return "<conditionalFormatting sqref=\"" + range + "\"><cfRule type=\"expression\" dxfId=\"" + dxf + "\" priority=\"" + priority + "\"><formula>" + xml(formula) + "</formula></cfRule></conditionalFormatting>";
	}

	/** A list validation of a range: strict (only the values of the list) or not (any value, the list as help) */
	public static String listValidation(String range, String formula, boolean strict, String errorTitle, String error)
	{
		StringBuilder sb = new StringBuilder("<dataValidation type=\"list\" allowBlank=\"1\" showErrorMessage=\"").append(strict ? 1 : 0).append("\"");
		if (strict && errorTitle != null)
			sb.append(" errorTitle=\"").append(xml(errorTitle)).append("\" error=\"").append(xml(error)).append("\"");
		return sb.append(" sqref=\"").append(range).append("\"><formula1>").append(xml(formula)).append("</formula1></dataValidation>").toString();
	}

	/** The .xlsx: its sheets (the first selected), its defined names (name, range or formula, sheet index or null) */
	public static void write(OutputStream os, List<Sheet> sheets, List<String[]> names)
			throws IOException
	{
		ZipOutputStream zip = new ZipOutputStream(os);

		StringBuilder types = new StringBuilder("<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>"
			+ "<Types xmlns=\"http://schemas.openxmlformats.org/package/2006/content-types\">"
			+ "<Default Extension=\"rels\" ContentType=\"application/vnd.openxmlformats-package.relationships+xml\"/>"
			+ "<Default Extension=\"xml\" ContentType=\"application/xml\"/>"
			+ "<Override PartName=\"/xl/workbook.xml\" ContentType=\"application/vnd.openxmlformats-officedocument.spreadsheetml.sheet.main+xml\"/>"
			+ "<Override PartName=\"/xl/styles.xml\" ContentType=\"application/vnd.openxmlformats-officedocument.spreadsheetml.styles+xml\"/>");
		StringBuilder rels = new StringBuilder("<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>"
			+ "<Relationships xmlns=\"http://schemas.openxmlformats.org/package/2006/relationships\">");
		StringBuilder workbook = new StringBuilder("<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>"
			+ "<workbook xmlns=\"http://schemas.openxmlformats.org/spreadsheetml/2006/main\" xmlns:r=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships\">"
			+ "<bookViews><workbookView activeTab=\"0\"/></bookViews><sheets>");
		for (int i = 0; i < sheets.size(); i++)
		{
			int n = i + 1;
			types.append("<Override PartName=\"/xl/worksheets/sheet").append(n).append(".xml\" ContentType=\"application/vnd.openxmlformats-officedocument.spreadsheetml.worksheet+xml\"/>");
			rels.append("<Relationship Id=\"rId").append(n).append("\" Type=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships/worksheet\" Target=\"worksheets/sheet").append(n).append(".xml\"/>");
			workbook.append("<sheet name=\"").append(xml(sheets.get(i).name)).append("\" sheetId=\"").append(n).append("\"");
			if (sheets.get(i).hidden)
				workbook.append(" state=\"hidden\"");
			workbook.append(" r:id=\"rId").append(n).append("\"/>");
		}
		types.append("</Types>");
		rels.append("<Relationship Id=\"rId").append(sheets.size() + 1).append("\" Type=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships/styles\" Target=\"styles.xml\"/></Relationships>");
		workbook.append("</sheets>");
		if (names != null && !names.isEmpty())
		{
			workbook.append("<definedNames>");
			for (String[] name : names)
			{
				workbook.append("<definedName name=\"").append(xml(name[0])).append("\"");
				if (name.length > 2 && name[2] != null)
					workbook.append(" localSheetId=\"").append(name[2]).append("\" hidden=\"1\"");
				workbook.append(">").append(xml(name[1])).append("</definedName>");
			}
			workbook.append("</definedNames>");
		}
		// Formulas written without their values: computed when opened
		workbook.append("<calcPr fullCalcOnLoad=\"1\"/></workbook>");

		put(zip, "[Content_Types].xml", types.toString());
		put(zip, "_rels/.rels", "<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>"
			+ "<Relationships xmlns=\"http://schemas.openxmlformats.org/package/2006/relationships\">"
			+ "<Relationship Id=\"rId1\" Type=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships/officeDocument\" Target=\"xl/workbook.xml\"/>"
			+ "</Relationships>");
		put(zip, "xl/workbook.xml", workbook.toString());
		put(zip, "xl/_rels/workbook.xml.rels", rels.toString());
		put(zip, "xl/styles.xml", styles());
		for (int i = 0; i < sheets.size(); i++)
			put(zip, "xl/worksheets/sheet" + (i + 1) + ".xml", sheets.get(i).xml);
		zip.finish();
	}

	/** The last row of a list starting on row 2 (at least row 2: an empty list is one empty cell) */
	public static int last(int count)
	{
		return Math.max(count + 1, 2);
	}

	/** The letter of a column (0: A ... 25: Z, 26: AA) */
	public static String column(int index)
	{
		StringBuilder sb = new StringBuilder();
		int i = index + 1;
		while (i > 0)
		{
			int r = (i - 1) % 26;
			sb.insert(0, (char) ('A' + r));
			i = (i - 1) / 26;
		}
		return sb.toString();
	}

	/** The text escaped for XML, without the characters XML does not allow */
	public static String xml(String value)
	{
		if (value == null)
			return "";
		StringBuilder sb = new StringBuilder(value.length());
		for (char c : value.toCharArray())
		{
			switch (c)
			{
				case '&' -> sb.append("&amp;");
				case '<' -> sb.append("&lt;");
				case '>' -> sb.append("&gt;");
				case '"' -> sb.append("&quot;");
				default ->
				{
					if (c >= 0x20 || c == '\t' || c == '\n' || c == '\r')
						sb.append(c);
				}
			}
		}
		return sb.toString();
	}

	private static void cell(StringBuilder sb, int column, int row, String value)
	{
		sb.append("<c r=\"").append(column(column)).append(row).append("\" t=\"inlineStr\"><is><t xml:space=\"preserve\">").append(xml(value)).append("</t></is></c>");
	}

	private static void cell(StringBuilder sb, int column, int row, String value, int style)
	{
		sb.append("<c r=\"").append(column(column)).append(row).append("\" s=\"").append(style).append("\" t=\"inlineStr\"><is><t xml:space=\"preserve\">").append(xml(value)).append("</t></is></c>");
	}

	private static void put(ZipOutputStream zip, String name, String content)
			throws IOException
	{
		zip.putNextEntry(new ZipEntry(name));
		zip.write(content.getBytes(StandardCharsets.UTF_8));
		zip.closeEntry();
	}

	private static String styles()
	{
		return "<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>"
			+ "<styleSheet xmlns=\"http://schemas.openxmlformats.org/spreadsheetml/2006/main\">"
			+ "<fonts count=\"2\"><font><sz val=\"11\"/><name val=\"Calibri\"/></font><font><b/><sz val=\"11\"/><color rgb=\"FFFFFFFF\"/><name val=\"Calibri\"/></font></fonts>"
			+ "<fills count=\"3\"><fill><patternFill patternType=\"none\"/></fill><fill><patternFill patternType=\"gray125\"/></fill>"
			+ "<fill><patternFill patternType=\"solid\"><fgColor rgb=\"FF3E7B5A\"/><bgColor indexed=\"64\"/></patternFill></fill></fills>"
			+ "<borders count=\"1\"><border><left/><right/><top/><bottom/><diagonal/></border></borders>"
			+ "<cellStyleXfs count=\"1\"><xf numFmtId=\"0\" fontId=\"0\" fillId=\"0\" borderId=\"0\"/></cellStyleXfs>"
			+ "<cellXfs count=\"3\">"
			+ "<xf numFmtId=\"0\" fontId=\"0\" fillId=\"0\" borderId=\"0\" xfId=\"0\"/>"
			+ "<xf numFmtId=\"0\" fontId=\"1\" fillId=\"2\" borderId=\"0\" xfId=\"0\" applyFont=\"1\" applyFill=\"1\" applyAlignment=\"1\"><alignment vertical=\"center\"/></xf>"
			+ "<xf numFmtId=\"49\" fontId=\"0\" fillId=\"0\" borderId=\"0\" xfId=\"0\" applyNumberFormat=\"1\"/>"
			+ "</cellXfs>"
			+ "<cellStyles count=\"1\"><cellStyle name=\"Normal\" xfId=\"0\" builtinId=\"0\"/></cellStyles>"
			+ "<dxfs count=\"2\">"
			+ "<dxf><font><color rgb=\"FFB42318\"/></font><fill><patternFill patternType=\"solid\"><bgColor rgb=\"FFFBE3E1\"/></patternFill></fill></dxf>"
			+ "<dxf><fill><patternFill patternType=\"solid\"><bgColor rgb=\"FFFFF4D6\"/></patternFill></fill></dxf>"
			+ "</dxfs>"
			+ "</styleSheet>";
	}
}
