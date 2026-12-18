package jhi.germinate.server.resource.germplasm;

import jakarta.annotation.security.PermitAll;
import jakarta.ws.rs.*;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.core.Context;
import jakarta.ws.rs.core.*;
import jhi.germinate.resource.GermplasmExportRequest;
import jhi.germinate.server.*;
import jhi.germinate.server.util.*;
import org.jooq.*;
import org.jooq.Record;
import org.jooq.impl.DSL;

import java.io.*;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.sql.*;
import java.util.*;
import java.util.stream.Collectors;

/**
 * COUSIN: the passport data of germplasm (all, some ids, the members of groups) with the MCPD descriptors as columns, in
 * the order and with the rules of the MCPD import (every column, codes as codes, dates as YYYYMMDD text, several values
 * separated by ";"). Formats:
 * xlsx: the file of the MCPD import (DATA and, with the metadata, ADDITIONAL_ATTRIBUTES);
 * csv: one table, the metadata as more columns on the right.
 */
@Path("germplasm/export/mcpd")
@Secured
@PermitAll
public class GermplasmMcpdExportResource
{
	private static final String XLSX = "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet";

	private static final String ACCENUMB      = "ACCENUMB";
	private static final String CONSERVATION  = "CONSERVATION";

	/** The MCPD columns of the import (McpdField of germinate-importer), each the column of mcpd of the same name */
	private static final List<String> MCPD = List.of("PUID", "INSTCODE", "ACCENUMB", "COLLNUMB", "COLLCODE", "COLLNAME", "COLLINSTADDRESS",
		"COLLMISSID", "GENUS", "SPECIES", "SPAUTHOR", "SUBTAXA", "SUBTAUTHOR", "CROPNAME", "ACCENAME", "ACQDATE", "ORIGCTY", "COLLSITE", "DECLATITUDE",
		"LATITUDE", "DECLONGITUDE", "LONGITUDE", "COORDUNCERT", "COORDDATUM", "GEOREFMETH", "ELEVATION", "COLLDATE", "BREDCODE", "BREDNAME", "SAMPSTAT",
		"ANCEST", "COLLSRC", "DONORCODE", "DONORNAME", "DONORNUMB", "OTHERNUMB", "DUPLSITE", "DUPLINSTNAME", "STORAGE", "MLSSTAT", "REMARKS");

	/** A germplasm without a mcpd row: what its other tables know */
	private static final Map<String, String> FALLBACKS = Map.of(
		"ACCENUMB", "g.`general_identifier`",
		"ACCENAME", "g.`number`",
		"GENUS", "t.`genus`",
		"SPECIES", "NULLIF(t.`species`, '')",
		"SPAUTHOR", "t.`species_author`",
		"SUBTAXA", "t.`subtaxa`",
		"SUBTAUTHOR", "t.`subtaxa_author`",
		"CROPNAME", "t.`cropname`");

	@Context
	protected SecurityContext securityContext;

	@POST
	@Consumes(MediaType.APPLICATION_JSON)
	@Produces({XLSX, "text/csv"})
	public Response postExport(GermplasmExportRequest request, @QueryParam("format") @DefaultValue("xlsx") String format)
			throws SQLException
	{
		if (!Set.of("xlsx", "csv").contains(format))
			return Response.status(Response.Status.BAD_REQUEST).build();

		AuthenticationFilter.UserDetails userDetails = (AuthenticationFilter.UserDetails) securityContext.getUserPrincipal();

		boolean includeAttributes = request != null && Boolean.TRUE.equals(request.getIncludeAttributes());

		List<String> columns = new ArrayList<>(MCPD);
		columns.add(CONSERVATION);
		columns.addAll(CousinMcpdColumns.COLUMNS.keySet());
		columns.addAll(CousinMcpdColumns.CODE_LINKS.keySet());

		List<String[]> rows = new ArrayList<>();
		List<String> attributes = new ArrayList<>();
		List<String[]> attributeRows = new ArrayList<>();

		try (Connection conn = Database.getConnection())
		{
			DSLContext context = Database.getContext(conn);
			Condition selection = selection(request, userDetails);

			Map<Integer, String> accenumbs = new LinkedHashMap<>();
			try (Cursor<Record> cursor = context.resultQuery(query(columns), selection).fetchLazy())
			{
				for (Record r : cursor)
				{
					String[] row = new String[columns.size()];
					for (int i = 0; i < row.length; i++)
						row[i] = text(r.get(i + 1));
					rows.add(row);
					accenumbs.put(r.get(0, Integer.class), row[columns.indexOf(ACCENUMB)]);
				}
			}

			if (includeAttributes)
				readAttributes(context, selection, accenumbs, attributes, attributeRows);
		}

		return switch (format)
		{
			case "csv" -> file(os -> writeCsv(os, columns, rows, attributes, attributeRows), "text/csv;charset=UTF-8", "csv");
			default -> file(os -> writeXlsx(os, columns, rows, includeAttributes ? attributes : null, attributeRows), XLSX, "xlsx");
		};
	}

	private static Response file(StreamingOutput output, String type, String extension)
	{
		return Response.ok(output).type(type).header("content-disposition", "attachment;filename=germplasm-mcpd." + extension).build();
	}

	/** The germplasm asked for: some ids, the members of groups the user can see, else all of them */
	private static Condition selection(GermplasmExportRequest request, AuthenticationFilter.UserDetails userDetails)
	{
		if (request != null && request.getIndividualIds() != null)
			return request.getIndividualIds().length < 1 ? DSL.falseCondition() : DSL.condition("g.`id` IN ({0})", list(request.getIndividualIds()));
		if (request != null && request.getGroupIds() != null)
			return request.getGroupIds().length < 1 ? DSL.falseCondition() : DSL.condition("g.`id` IN (SELECT gm.`foreign_id` FROM `groupmembers` gm JOIN `groups` gr ON gr.`id` = gm.`group_id` "
					+ "JOIN `grouptypes` gt ON gt.`id` = gr.`grouptype_id` WHERE gt.`target_table` = 'germinatebase' AND gr.`id` IN ({0}) AND (gr.`visibility` = 1 OR gr.`created_by` = {1}))",
				list(request.getGroupIds()), DSL.val(userDetails == null ? null : userDetails.getId(), Integer.class));
		return DSL.trueCondition();
	}

	private static QueryPart list(Integer[] ids)
	{
		return DSL.list(Arrays.stream(ids).filter(Objects::nonNull).map(DSL::val).collect(Collectors.toList()));
	}

	private static String query(List<String> columns)
	{
		StringBuilder sb = new StringBuilder("SELECT g.`id`");
		for (String column : columns)
		{
			sb.append(", ");
			switch (column)
			{
				case CONSERVATION -> sb.append("g.`conservation`");
				default ->
				{
					String[] link = CousinMcpdColumns.CODE_LINKS.get(column);
					if (link != null)
						sb.append("(SELECT GROUP_CONCAT(l.`code` ORDER BY l.`code` SEPARATOR ';') FROM `").append(link[0]).append("` l WHERE l.`germinatebase_id` = g.`id`)");
					else if (FALLBACKS.containsKey(column))
						sb.append("IF(m.`germinatebase_id` IS NULL, ").append(FALLBACKS.get(column)).append(", m.`").append(column.toLowerCase(Locale.ROOT)).append("`)");
					else
						sb.append("m.`").append(column.toLowerCase(Locale.ROOT)).append("`");
				}
			}
		}
		return sb.append(" FROM `germinatebase` g LEFT JOIN `mcpd` m ON m.`germinatebase_id` = g.`id` LEFT JOIN `taxonomies` t ON t.`id` = g.`taxonomy_id` "
			+ "WHERE {0} ORDER BY g.`id`").toString();
	}

	/** The metadata, a column per label: only germplasm with some; LASTUPDATE left out (the import sets it itself) */
	private static void readAttributes(DSLContext context, Condition selection, Map<Integer, String> accenumbs, List<String> attributes, List<String[]> attributeRows)
	{
		Map<String, Integer> index = new TreeMap<>(String.CASE_INSENSITIVE_ORDER);
		Map<Integer, Map<Integer, String>> values = new HashMap<>();

		for (Record r : context.fetch("SELECT d.`foreign_id`, a.`name`, d.`value` FROM `attributedata` d JOIN `attributes` a ON a.`id` = d.`attribute_id` JOIN `germinatebase` g ON g.`id` = d.`foreign_id` "
			+ "WHERE a.`target_table` = 'germinatebase' AND a.`name` <> 'LASTUPDATE' AND d.`value` IS NOT NULL AND d.`value` <> '' AND {0} ORDER BY a.`name`, a.`id`, d.`id`", selection))
		{
			String name = r.get(1, String.class);
			Integer column = index.get(name);
			if (column == null)
			{
				column = attributes.size();
				index.put(name, column);
				attributes.add(name);
			}
			// Several values of a label: in one cell
			values.computeIfAbsent(r.get(0, Integer.class), k -> new HashMap<>()).merge(column, text(r.get(2)), (a, b) -> a.equals(b) ? a : a + ";" + b);
		}

		accenumbs.forEach((id, accenumb) -> {
			Map<Integer, String> own = values.get(id);
			if (own == null)
				return;
			String[] row = new String[attributes.size() + 1];
			row[0] = accenumb;
			own.forEach((column, value) -> row[column + 1] = value);
			attributeRows.add(row);
		});
	}

	/** A value as the import reads it: numbers without useless zeros, yes/no as 1/0 */
	private static String text(Object value)
	{
		if (value == null)
			return null;
		if (value instanceof BigDecimal)
		{
			BigDecimal number = (BigDecimal) value;
			return number.signum() == 0 ? "0" : number.stripTrailingZeros().toPlainString();
		}
		if (value instanceof Boolean)
			return (Boolean) value ? "1" : "0";
		return value.toString().trim();
	}

	private static void writeXlsx(OutputStream os, List<String> columns, List<String[]> rows, List<String> attributes, List<String[]> attributeRows)
			throws IOException
	{
		List<CousinXlsx.Sheet> sheets = new ArrayList<>();
		sheets.add(new CousinXlsx.Sheet("DATA", false, CousinXlsx.dataSheet(columns.toArray(new String[0]), rows, true)));
		// No metadata asked for (attributes null): no sheet for them
		if (attributes != null)
		{
			List<String> attributeColumns = new ArrayList<>(List.of(ACCENUMB));
			attributeColumns.addAll(attributes);
			sheets.add(new CousinXlsx.Sheet("ADDITIONAL_ATTRIBUTES", false, CousinXlsx.dataSheet(attributeColumns.toArray(new String[0]), attributeRows, false)));
		}
		CousinXlsx.write(os, sheets, null);
	}

	private static void writeCsv(OutputStream os, List<String> columns, List<String[]> rows, List<String> attributes, List<String[]> attributeRows)
			throws IOException
	{
		Map<String, String[]> byAccenumb = new HashMap<>();
		attributeRows.forEach(r -> byAccenumb.put(r[0], r));
		int accenumb = columns.indexOf(ACCENUMB);

		BufferedWriter writer = new BufferedWriter(new OutputStreamWriter(os, StandardCharsets.UTF_8));
		// So that Excel reads it as UTF-8
		writer.write('\uFEFF');
		List<String> header = new ArrayList<>(columns);
		header.addAll(attributes);
		writeLine(writer, header);
		for (String[] row : rows)
		{
			List<String> line = new ArrayList<>(Arrays.asList(row));
			String[] own = byAccenumb.get(row[accenumb]);
			for (int i = 0; i < attributes.size(); i++)
				line.add(own == null ? null : own[i + 1]);
			writeLine(writer, line);
		}
		writer.flush();
	}

	private static void writeLine(Writer writer, List<String> values)
			throws IOException
	{
		for (int i = 0; i < values.size(); i++)
		{
			if (i > 0)
				writer.write(',');
			String value = values.get(i);
			if (value == null)
				continue;
			if (value.contains(",") || value.contains("\"") || value.contains("\n") || value.contains("\r"))
				value = "\"" + value.replace("\"", "\"\"") + "\"";
			writer.write(value);
		}
		writer.write("\r\n");
	}
}
