package jhi.germinate.server.resource.importers;

import jakarta.ws.rs.*;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.core.*;
import jhi.germinate.resource.enums.UserType;
import jhi.germinate.server.*;
import jhi.germinate.server.resource.ContextResource;
import jhi.germinate.server.resource.groups.GroupResource;
import jhi.germinate.server.util.*;
import org.jooq.DSLContext;

import java.sql.*;
import java.util.*;

import static jhi.germinate.server.database.codegen.tables.Germinatebase.GERMINATEBASE;
import static jhi.germinate.server.database.codegen.tables.Groups.GROUPS;
import static jhi.germinate.server.database.codegen.tables.Grouptypes.GROUPTYPES;

/**
 * COUSIN: the template of the group import (CousinGroupImporter), made when downloaded:
 * <ul>
 *     <li>GROUPS: the new groups, a row each: Name, Type (Germplasm, Marker, Location), Description, Visibility (Public,
 *     Private). Red: a name used twice, or by an existing group of the type; yellow: a required value missing.</li>
 *     <li>MEMBERS: a row per member: Group (the new groups and the existing ones the user can add to), Item. Germplasm
 *     groups: Item a list of the germplasm (typing filters it in recent Excel), red when not one of them; markers and
 *     locations are checked by the import only (too many for the file). Red: a group that is neither new nor existing.</li>
 * </ul>
 * Hidden: the germplasm, the existing groups the user can add to (public ones, their own; administrators: all) with
 * their type, all the group names (the list of MEMBERS), the lists.
 */
@Path("import/template-file/groups")
@Secured
public class CousinGroupTemplateResource extends ContextResource
{
	private static final int ROWS_GROUPS  = 500;
	private static final int ROWS_MEMBERS = 20000;

	/** The label of a group type in the template, by its table */
	public static String typeLabel(String targetTable)
	{
		if (targetTable == null)
			return null;
		return switch (targetTable)
		{
			case "germinatebase" -> "Germplasm";
			case "markers" -> "Marker";
			case "locations" -> "Location";
			default -> null;
		};
	}

	@GET
	@Produces("application/vnd.openxmlformats-officedocument.spreadsheetml.sheet")
	@Secured(UserType.DATA_CURATOR)
	public Response getTemplate()
			throws SQLException
	{
		AuthenticationFilter.UserDetails userDetails = (AuthenticationFilter.UserDetails) securityContext.getUserPrincipal();

		List<String[]> germplasm = new ArrayList<>();
		List<String[]> existing = new ArrayList<>();
		Set<String> names = new TreeSet<>(String.CASE_INSENSITIVE_ORDER);

		try (Connection conn = Database.getConnection())
		{
			DSLContext context = Database.getContext(conn);
			context.select(GERMINATEBASE.NAME).from(GERMINATEBASE).where(GERMINATEBASE.NAME.isNotNull()).orderBy(GERMINATEBASE.NAME)
				   .forEach(r -> germplasm.add(new String[]{r.value1()}));
			context.select(GROUPS.NAME, GROUPTYPES.TARGET_TABLE)
				   .from(GROUPS)
				   .leftJoin(GROUPTYPES).on(GROUPTYPES.ID.eq(GROUPS.GROUPTYPE_ID))
				   .where(GroupResource.membersAddableBy(userDetails))
				   .and(GROUPS.NAME.isNotNull())
				   .orderBy(GROUPS.NAME)
				   .forEach(r -> {
					   String type = typeLabel(r.value2());
					   if (type != null)
					   {
						   existing.add(new String[]{r.value1(), type});
						   names.add(r.value1());
					   }
				   });
		}

		StreamingOutput output = os -> write(os, germplasm, existing, names);

		return Response.ok(output)
					   .type("application/vnd.openxmlformats-officedocument.spreadsheetml.sheet")
					   .header("content-disposition", "attachment;filename=groups.xlsx")
					   .build();
	}

	/** The template: the germplasm, the existing groups (name, type) and their names */
	public static void write(java.io.OutputStream os, List<String[]> germplasm, List<String[]> existing, Set<String> names)
			throws java.io.IOException
	{
		int lastExisting = CousinXlsx.last(existing.size());
		String existingNames = "EXISTING!$A$2:$A$" + lastExisting;
		String existingTypes = "EXISTING!$B$2:$B$" + lastExisting;
		String newNames = "GROUPS!$A$2:$A$" + (ROWS_GROUPS + 1);
		String newTypes = "GROUPS!$B$2:$B$" + (ROWS_GROUPS + 1);
		// The type of the group of a row of MEMBERS: a new one, else an existing one
		String memberType = "IFERROR(VLOOKUP($A2,GROUPS!$A$2:$B$" + (ROWS_GROUPS + 1) + ",2,0),IFERROR(VLOOKUP($A2,EXISTING!$A$2:$B$" + lastExisting + ",2,0),\"\"))";

		String groupsAfter = "<autoFilter ref=\"A1:D" + (ROWS_GROUPS + 1) + "\"/>"
			// Red: a name used twice for a type, or by an existing group of the type
			+ CousinXlsx.conditional("A2:A" + (ROWS_GROUPS + 1), CousinXlsx.DXF_RED, 1,
			"AND($A2<>\"\",OR(COUNTIFS(" + newNames + ",$A2," + newTypes + ",$B2)>1,COUNTIFS(" + existingNames + ",$A2," + existingTypes + ",$B2)>0))")
			// Yellow: a row started needs a name, a type and a visibility
			+ CousinXlsx.conditional("A2:B" + (ROWS_GROUPS + 1) + " D2:D" + (ROWS_GROUPS + 1), CousinXlsx.DXF_YELLOW, 2, "AND(COUNTA($A2:$D2)>0,A2=\"\")")
			+ "<dataValidations count=\"2\">"
			+ CousinXlsx.listValidation("B2:B" + (ROWS_GROUPS + 1), "LISTS!$A$1:$A$3", true, "Type", "Germplasm, Marker or Location")
			+ CousinXlsx.listValidation("D2:D" + (ROWS_GROUPS + 1), "LISTS!$B$1:$B$2", true, "Visibility", "Public or Private")
			+ "</dataValidations>";

		String membersAfter = "<autoFilter ref=\"A1:B" + (ROWS_MEMBERS + 1) + "\"/>"
			// Red: a group neither new nor existing; a germplasm not found
			+ CousinXlsx.conditional("A2:A" + (ROWS_MEMBERS + 1), CousinXlsx.DXF_RED, 1,
			"AND($A2<>\"\",COUNTIF(" + newNames + ",$A2)=0,COUNTIF(" + existingNames + ",$A2)=0)")
			+ CousinXlsx.conditional("B2:B" + (ROWS_MEMBERS + 1), CousinXlsx.DXF_RED, 2,
			"AND($B2<>\"\"," + memberType + "=\"Germplasm\",COUNTIF(Germplasm,$B2)=0)")
			// Yellow: a row started needs a group and an item
			+ CousinXlsx.conditional("A2:B" + (ROWS_MEMBERS + 1), CousinXlsx.DXF_YELLOW, 3, "AND(COUNTA($A2:$B2)>0,A2=\"\")")
			+ "<dataValidations count=\"2\">"
			+ CousinXlsx.listValidation("A2:A" + (ROWS_MEMBERS + 1), "GroupNames", false, null, null)
			+ CousinXlsx.listValidation("B2:B" + (ROWS_MEMBERS + 1), "IF(" + memberType + "=\"Germplasm\",Germplasm,LISTS!$D$1)", false, null, null)
			+ "</dataValidations>";

		// All the group names (the list of Group in MEMBERS): the existing ones, then those of GROUPS (formulas)
		StringBuilder all = new StringBuilder("<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>"
			+ "<worksheet xmlns=\"http://schemas.openxmlformats.org/spreadsheetml/2006/main\"><sheetData>");
		int row = 1;
		for (String name : names)
		{
			all.append("<row r=\"").append(row).append("\"><c r=\"A").append(row).append("\" t=\"inlineStr\"><is><t xml:space=\"preserve\">")
			   .append(CousinXlsx.xml(name)).append("</t></is></c></row>");
			row++;
		}
		for (int i = 2; i <= ROWS_GROUPS + 1; i++)
		{
			all.append("<row r=\"").append(row).append("\"><c r=\"A").append(row).append("\" t=\"str\"><f>")
			   .append(CousinXlsx.xml("IF(GROUPS!A" + i + "=\"\",\"\",GROUPS!A" + i + ")")).append("</f></c></row>");
			row++;
		}
		all.append("</sheetData></worksheet>");

		List<CousinXlsx.Sheet> sheets = List.of(
			new CousinXlsx.Sheet("GROUPS", false, CousinXlsx.inputSheet(new String[]{"Name", "Type", "Description", "Visibility"}, new int[]{34, 14, 50, 13}, null, true, groupsAfter)),
			new CousinXlsx.Sheet("MEMBERS", false, CousinXlsx.inputSheet(new String[]{"Group", "Item"}, new int[]{34, 40}, null, false, membersAfter)),
			new CousinXlsx.Sheet("GERMPLASM", true, CousinXlsx.listSheet(new String[]{"Name"}, germplasm)),
			new CousinXlsx.Sheet("EXISTING", true, CousinXlsx.listSheet(new String[]{"Name", "Type"}, existing)),
			new CousinXlsx.Sheet("ALLGROUPS", true, all.toString()),
			new CousinXlsx.Sheet("LISTS", true, CousinXlsx.listSheet(null, List.of(
				new String[]{"Germplasm", "Public"}, new String[]{"Marker", "Private"}, new String[]{"Location"})))
		);
		List<String[]> definedNames = List.of(
			new String[]{"_xlnm._FilterDatabase", "GROUPS!$A$1:$D$" + (ROWS_GROUPS + 1), "0"},
			new String[]{"_xlnm._FilterDatabase", "MEMBERS!$A$1:$B$" + (ROWS_MEMBERS + 1), "1"},
			new String[]{"Germplasm", "GERMPLASM!$A$2:$A$" + CousinXlsx.last(germplasm.size())},
			// The existing names and as many of GROUPS as are filled in
			new String[]{"GroupNames", "OFFSET(ALLGROUPS!$A$1,0,0,MAX(1," + names.size() + "+COUNTA(" + newNames + ")),1)"}
		);

		CousinXlsx.write(os, sheets, definedNames);
	}
}
