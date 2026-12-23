package jhi.germinate.server.resource.importers;

import jakarta.ws.rs.*;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.core.*;
import jhi.germinate.resource.enums.UserType;
import jhi.germinate.server.Database;
import jhi.germinate.server.resource.ContextResource;
import jhi.germinate.server.util.*;
import org.jooq.DSLContext;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.sql.*;
import java.util.*;

/**
 * COUSIN: the template of the genotype import, made when downloaded with the germplasm list chosen on the upload page
 * (CousinTemplates.GermplasmList). No METADATA nor COLLABORATORS: the dataset, its collaborators and the marker type
 * are chosen on the page.
 * <ul>
 *     <li>xlsx, GERMPLASM_BY_MARKER: DATA with the rows "Linkage Group / Chromosome", "Position", "Lines/Markers" (the
 *     markers on their right) and the germplasm below, a row each.</li>
 *     <li>xlsx, MARKER_BY_GERMPLASM: DATA with the columns "Linkage Group / Chromosome", "Position", "Lines/Markers"
 *     and the germplasm on their right, a column each (the markers below, a row each).</li>
 *     <li>txt: the flat text format (tab separated), the three rows then a germplasm per row.</li>
 * </ul>
 * Excel: hidden GERMPLASM (the list: the germplasm cells take only those) and TEMPLATE (an Excel file of this template,
 * not a legacy one, on the upload page).
 */
@Path("import/template-file/genotype")
@Secured
public class CousinGenotypeTemplateResource extends ContextResource
{
	private static final String CHROMOSOME = "Linkage Group / Chromosome";
	private static final String POSITION   = "Position";
	private static final String MARKERS    = "Lines/Markers";
	/** The columns of an Excel sheet, less the three of the headers */
	private static final int    MAX_COLUMNS = 16384 - 3;

	@POST
	@Consumes(MediaType.APPLICATION_JSON)
	@Produces({"application/vnd.openxmlformats-officedocument.spreadsheetml.sheet", MediaType.TEXT_PLAIN})
	@Secured(UserType.DATA_CURATOR)
	@SuppressWarnings("unchecked")
	public Response postTemplate(CousinTemplates.GermplasmList list, @QueryParam("format") String format, @QueryParam("orientation") String orientation)
			throws SQLException
	{
		boolean text = Objects.equals(format, "txt");
		boolean markerRows = Objects.equals(orientation, "MARKER_BY_GERMPLASM");
		if (!text && !Objects.equals(format, "xlsx"))
			return Response.status(Response.Status.BAD_REQUEST).entity("Format: xlsx or txt.").type(MediaType.TEXT_PLAIN).build();
		if (!text && !markerRows && !Objects.equals(orientation, "GERMPLASM_BY_MARKER"))
			return Response.status(Response.Status.BAD_REQUEST).entity("Orientation: GERMPLASM_BY_MARKER or MARKER_BY_GERMPLASM.").type(MediaType.TEXT_PLAIN).build();

		List<String[]> chosen;
		try (Connection conn = Database.getConnection())
		{
			DSLContext context = Database.getContext(conn);
			Response resolved = CousinTemplates.germplasmList(context, (jhi.germinate.server.AuthenticationFilter.UserDetails) securityContext.getUserPrincipal(), list);
			if (resolved.getStatus() != Response.Status.OK.getStatusCode())
				return resolved;
			chosen = CousinTemplates.germplasmNames(context, (Map<String, Object>) resolved.getEntity());
		}

		if (text)
		{
			StreamingOutput output = os -> {
				Writer w = new BufferedWriter(new OutputStreamWriter(os, StandardCharsets.UTF_8));
				w.write(CHROMOSOME + "\t\n" + POSITION + "\t\n" + MARKERS + "\t\n");
				for (String[] g : chosen)
					w.write(g[0] + "\n");
				w.flush();
			};
			return Response.ok(output)
						   .type(MediaType.TEXT_PLAIN + ";charset=utf-8")
						   .header("content-disposition", "attachment;filename=genotype.txt")
						   .build();
		}

		if (markerRows && chosen.size() > MAX_COLUMNS)
			return Response.status(Response.Status.BAD_REQUEST).entity("Too many germplasm for a column each: at most " + MAX_COLUMNS + ".").type(MediaType.TEXT_PLAIN).build();

		StreamingOutput output = os -> write(os, chosen, markerRows);
		return Response.ok(output)
					   .type("application/vnd.openxmlformats-officedocument.spreadsheetml.sheet")
					   .header("content-disposition", "attachment;filename=genotype.xlsx")
					   .build();
	}

	private static void write(OutputStream os, List<String[]> chosen, boolean markerRows)
			throws IOException
	{
		String names = "Germplasm";
		String error = "A germplasm of the list chosen on the upload page.";
		StringBuilder sb = new StringBuilder("<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>"
			+ "<worksheet xmlns=\"http://schemas.openxmlformats.org/spreadsheetml/2006/main\">"
			+ "<sheetViews><sheetView tabSelected=\"1\" workbookViewId=\"0\">");
		if (markerRows)
		{
			// The headers on the first row, the germplasm on their right: frozen above row 2 and left of column D
			sb.append("<pane xSplit=\"3\" ySplit=\"1\" topLeftCell=\"D2\" activePane=\"bottomRight\" state=\"frozen\"/><selection pane=\"bottomRight\" activeCell=\"D2\" sqref=\"D2\"/></sheetView></sheetViews>")
			  .append("<sheetFormatPr defaultRowHeight=\"15\"/><cols>")
			  .append("<col min=\"1\" max=\"3\" width=\"28\" customWidth=\"1\" style=\"").append(CousinXlsx.STYLE_TEXT).append("\"/>")
			  .append("<col min=\"4\" max=\"16384\" width=\"16\" customWidth=\"1\" style=\"").append(CousinXlsx.STYLE_TEXT).append("\"/>")
			  .append("</cols><sheetData><row r=\"1\" ht=\"22\" customHeight=\"1\">");
			String[] headers = {CHROMOSOME, POSITION, MARKERS};
			for (int i = 0; i < headers.length; i++)
				cell(sb, CousinXlsx.column(i) + "1", headers[i], CousinXlsx.STYLE_HEADER);
			for (int i = 0; i < chosen.size(); i++)
				cell(sb, CousinXlsx.column(i + 3) + "1", chosen.get(i)[0], CousinXlsx.STYLE_HEADER);
			sb.append("</row></sheetData>");
			if (!chosen.isEmpty())
				sb.append("<dataValidations count=\"1\">")
				  .append(CousinXlsx.listValidation("D1:" + CousinXlsx.column(chosen.size() + 2) + "1", names, true, "Invalid value", error))
				  .append("</dataValidations>");
		}
		else
		{
			// The headers in the first column, the germplasm below: frozen above row 4 and left of column B
			sb.append("<pane xSplit=\"1\" ySplit=\"3\" topLeftCell=\"B4\" activePane=\"bottomRight\" state=\"frozen\"/><selection pane=\"bottomRight\" activeCell=\"B4\" sqref=\"B4\"/></sheetView></sheetViews>")
			  .append("<sheetFormatPr defaultRowHeight=\"15\"/><cols>")
			  .append("<col min=\"1\" max=\"1\" width=\"30\" customWidth=\"1\" style=\"").append(CousinXlsx.STYLE_TEXT).append("\"/>")
			  .append("<col min=\"2\" max=\"16384\" width=\"14\" customWidth=\"1\" style=\"").append(CousinXlsx.STYLE_TEXT).append("\"/>")
			  .append("</cols><sheetData>");
			String[] headers = {CHROMOSOME, POSITION, MARKERS};
			for (int i = 0; i < headers.length; i++)
			{
				sb.append("<row r=\"").append(i + 1).append("\">");
				cell(sb, "A" + (i + 1), headers[i], CousinXlsx.STYLE_HEADER);
				sb.append("</row>");
			}
			for (int i = 0; i < chosen.size(); i++)
			{
				sb.append("<row r=\"").append(i + 4).append("\">");
				cell(sb, "A" + (i + 4), chosen.get(i)[0], CousinXlsx.STYLE_TEXT);
				sb.append("</row>");
			}
			sb.append("</sheetData>");
			if (!chosen.isEmpty())
				sb.append("<dataValidations count=\"1\">")
				  .append(CousinXlsx.listValidation("A4:A" + (chosen.size() + 3), names, true, "Invalid value", error))
				  .append("</dataValidations>");
		}
		sb.append("</worksheet>");

		List<CousinXlsx.Sheet> sheets = List.of(
			new CousinXlsx.Sheet("DATA", false, sb.toString()),
			new CousinXlsx.Sheet("GERMPLASM", true, CousinXlsx.listSheet(new String[]{"Name", "Display name"}, chosen)),
			new CousinXlsx.Sheet("TEMPLATE", true, CousinXlsx.listSheet(new String[]{"Template"}, List.<String[]>of(new String[]{markerRows ? "genotype MARKER_BY_GERMPLASM" : "genotype GERMPLASM_BY_MARKER"})))
		);
		List<String[]> definedNames = List.<String[]>of(
			new String[]{"Germplasm", "GERMPLASM!$A$2:$A$" + CousinXlsx.last(chosen.size())}
		);
		CousinXlsx.write(os, sheets, definedNames);
	}

	private static void cell(StringBuilder sb, String ref, String value, int style)
	{
		sb.append("<c r=\"").append(ref).append("\" s=\"").append(style).append("\" t=\"inlineStr\"><is><t>").append(CousinXlsx.xml(value)).append("</t></is></c>");
	}
}
