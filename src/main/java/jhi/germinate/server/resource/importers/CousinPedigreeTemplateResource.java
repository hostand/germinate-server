package jhi.germinate.server.resource.importers;

import jakarta.ws.rs.*;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.core.*;
import jhi.germinate.resource.enums.UserType;
import jhi.germinate.server.Database;
import jhi.germinate.server.resource.ContextResource;
import jhi.germinate.server.util.*;
import org.jooq.DSLContext;

import java.sql.*;
import java.util.*;

import static jhi.germinate.server.database.codegen.tables.Germinatebase.GERMINATEBASE;
import static jhi.germinate.server.database.codegen.tables.Pedigreenotations.PEDIGREENOTATIONS;

/**
 * COUSIN: the template of the pedigree import (CousinPedigreeImporter), made when downloaded:
 * <ul>
 *     <li>PARENTS: a row per germplasm: Germplasm, Female parent, Male parent, Parents' sex known? (Yes, No: both
 *     parents then stored without sex), Crossing procedure. Red: a germplasm not found, twice in the sheet, or its own
 *     parent; yellow: a row without germplasm or without any parent.</li>
 *     <li>STRINGS (optional): Germplasm, Pedigree string, Notation (the notations of the database, a new one allowed).
 *     Red: a germplasm not found, the same germplasm twice with a notation; yellow: a value missing.</li>
 * </ul>
 * Hidden: the germplasm (names, display names), the notations (not MCPD: that of the MCPD import), the lists. The
 * dataset is chosen on the upload page. POST: with the germplasm list chosen on the page (CousinTemplates.GermplasmList,
 * required there): the Germplasm columns take only those (LIST, hidden; red otherwise), the parents any germplasm. GET:
 * without a list (any germplasm in every column).
 */
@Path("import/template-file/pedigree")
@Secured
public class CousinPedigreeTemplateResource extends ContextResource
{
	private static final int ROWS = 20000;

	@GET
	@Produces("application/vnd.openxmlformats-officedocument.spreadsheetml.sheet")
	@Secured(UserType.DATA_CURATOR)
	public Response getTemplate()
			throws SQLException
	{
		List<String[]> germplasm = new ArrayList<>();
		List<String[]> notations = new ArrayList<>();

		try (Connection conn = Database.getConnection())
		{
			DSLContext context = Database.getContext(conn);
			context.select(GERMINATEBASE.NAME, GERMINATEBASE.DISPLAY_NAME).from(GERMINATEBASE).where(GERMINATEBASE.NAME.isNotNull()).orderBy(GERMINATEBASE.NAME)
				   .forEach(r -> germplasm.add(new String[]{r.value1(), r.value2()}));
			context.select(PEDIGREENOTATIONS.NAME).from(PEDIGREENOTATIONS)
				   .where(PEDIGREENOTATIONS.NAME.ne(CousinDatasetUpload.MCPD_DATASET))
				   .orderBy(PEDIGREENOTATIONS.NAME)
				   .forEach(r -> notations.add(new String[]{r.value1()}));
		}

		StreamingOutput output = os -> write(os, null, germplasm, notations);

		return Response.ok(output)
					   .type("application/vnd.openxmlformats-officedocument.spreadsheetml.sheet")
					   .header("content-disposition", "attachment;filename=pedigree.xlsx")
					   .build();
	}

	@POST
	@Consumes(MediaType.APPLICATION_JSON)
	@Produces("application/vnd.openxmlformats-officedocument.spreadsheetml.sheet")
	@Secured(UserType.DATA_CURATOR)
	@SuppressWarnings("unchecked")
	public Response postTemplate(CousinTemplates.GermplasmList list)
			throws SQLException
	{
		List<String[]> chosen;
		List<String[]> germplasm = new ArrayList<>();
		List<String[]> notations = new ArrayList<>();

		try (Connection conn = Database.getConnection())
		{
			DSLContext context = Database.getContext(conn);
			Response resolved = CousinTemplates.germplasmList(context, (jhi.germinate.server.AuthenticationFilter.UserDetails) securityContext.getUserPrincipal(), list);
			if (resolved.getStatus() != Response.Status.OK.getStatusCode())
				return resolved;
			chosen = CousinTemplates.germplasmNames(context, (Map<String, Object>) resolved.getEntity());
			context.select(GERMINATEBASE.NAME, GERMINATEBASE.DISPLAY_NAME).from(GERMINATEBASE).where(GERMINATEBASE.NAME.isNotNull()).orderBy(GERMINATEBASE.NAME)
				   .forEach(r -> germplasm.add(new String[]{r.value1(), r.value2()}));
			context.select(PEDIGREENOTATIONS.NAME).from(PEDIGREENOTATIONS)
				   .where(PEDIGREENOTATIONS.NAME.ne(CousinDatasetUpload.MCPD_DATASET))
				   .orderBy(PEDIGREENOTATIONS.NAME)
				   .forEach(r -> notations.add(new String[]{r.value1()}));
		}

		StreamingOutput output = os -> write(os, chosen, germplasm, notations);

		return Response.ok(output)
					   .type("application/vnd.openxmlformats-officedocument.spreadsheetml.sheet")
					   .header("content-disposition", "attachment;filename=pedigree.xlsx")
					   .build();
	}

	/** The template: the germplasm list (null: none), every germplasm (name, display name) and the notations */
	public static void write(java.io.OutputStream os, List<String[]> chosen, List<String[]> germplasm, List<String[]> notations)
			throws java.io.IOException
	{
		int last = ROWS + 1;
		String displayNames = "GERMPLASM!$B$2:$B$" + CousinXlsx.last(germplasm.size());
		// Not a germplasm: neither a name nor a display name
		String notFound = "COUNTIF(Germplasm,%1$s)=0,COUNTIF(" + displayNames + ",%1$s)=0";
		// The Germplasm columns: those of the list (strict), else any germplasm (the list as help)
		boolean listed = chosen != null;
		String listName = listed ? "ListGermplasm" : "Germplasm";
		String notListed = listed ? "COUNTIF(ListGermplasm,%1$s)=0" : notFound;
		String listError = "A germplasm of the list chosen on the upload page.";

		String parentsAfter = "<autoFilter ref=\"A1:E" + last + "\"/>"
			+ CousinXlsx.conditional("A2:A" + last, CousinXlsx.DXF_RED, 1,
			"AND($A2<>\"\",OR(AND(" + String.format(notListed, "$A2") + "),COUNTIF($A$2:$A$" + last + ",$A2)>1))")
			+ CousinXlsx.conditional("B2:C" + last, CousinXlsx.DXF_RED, 2,
			"AND(B2<>\"\",OR(AND(" + String.format(notFound, "B2") + "),B2=$A2))")
			// Yellow: a row started needs a germplasm and at least a parent
			+ CousinXlsx.conditional("A2:A" + last, CousinXlsx.DXF_YELLOW, 3, "AND(COUNTA($A2:$E2)>0,$A2=\"\")")
			+ CousinXlsx.conditional("B2:C" + last, CousinXlsx.DXF_YELLOW, 4, "AND($A2<>\"\",$B2=\"\",$C2=\"\")")
			+ "<dataValidations count=\"3\">"
			+ CousinXlsx.listValidation("A2:A" + last, listName, listed, "Invalid value", listError)
			+ CousinXlsx.listValidation("B2:C" + last, "Germplasm", false, null, null)
			+ CousinXlsx.listValidation("D2:D" + last, "LISTS!$A$1:$A$2", true, "Parents' sex known?", "Yes or No (empty: Yes)")
			+ "</dataValidations>";

		String stringsAfter = "<autoFilter ref=\"A1:C" + last + "\"/>"
			+ CousinXlsx.conditional("A2:A" + last, CousinXlsx.DXF_RED, 1,
			"AND($A2<>\"\",OR(AND(" + String.format(notListed, "$A2") + "),COUNTIFS($A$2:$A$" + last + ",$A2,$C$2:$C$" + last + ",$C2)>1))")
			+ CousinXlsx.conditional("A2:C" + last, CousinXlsx.DXF_YELLOW, 2, "AND(COUNTA($A2:$C2)>0,A2=\"\")")
			+ "<dataValidations count=\"2\">"
			+ CousinXlsx.listValidation("A2:A" + last, listName, listed, "Invalid value", listError)
			+ CousinXlsx.listValidation("C2:C" + last, "Notations", false, null, null)
			+ "</dataValidations>";

		List<CousinXlsx.Sheet> sheets = new ArrayList<>(List.of(
			new CousinXlsx.Sheet("PARENTS", false, CousinXlsx.inputSheet(new String[]{"Germplasm", "Female parent", "Male parent", "Parents' sex known?", "Crossing procedure"}, new int[]{30, 30, 30, 20, 50}, null, true, parentsAfter)),
			new CousinXlsx.Sheet("STRINGS", false, CousinXlsx.inputSheet(new String[]{"Germplasm", "Pedigree string", "Notation"}, new int[]{30, 60, 24}, null, false, stringsAfter)),
			new CousinXlsx.Sheet("GERMPLASM", true, CousinXlsx.listSheet(new String[]{"Name", "Display name"}, germplasm)),
			new CousinXlsx.Sheet("NOTATIONS", true, CousinXlsx.listSheet(new String[]{"Name"}, notations)),
			new CousinXlsx.Sheet("LISTS", true, CousinXlsx.listSheet(null, List.<String[]>of(new String[]{"Yes"}, new String[]{"No"})))
		));
		if (listed)
			sheets.add(new CousinXlsx.Sheet("LIST", true, CousinXlsx.listSheet(new String[]{"Name", "Display name"}, chosen)));
		List<String[]> definedNames = new ArrayList<>(List.of(
			new String[]{"_xlnm._FilterDatabase", "PARENTS!$A$1:$E$" + last, "0"},
			new String[]{"_xlnm._FilterDatabase", "STRINGS!$A$1:$C$" + last, "1"},
			new String[]{"Germplasm", "GERMPLASM!$A$2:$A$" + CousinXlsx.last(germplasm.size())},
			new String[]{"Notations", "NOTATIONS!$A$2:$A$" + CousinXlsx.last(notations.size())}
		));
		if (listed)
			definedNames.add(new String[]{"ListGermplasm", "LIST!$A$2:$A$" + CousinXlsx.last(chosen.size())});

		CousinXlsx.write(os, sheets, definedNames);
	}
}
