package jhi.germinate.server.resource.importers;

import jakarta.ws.rs.*;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.core.*;
import jhi.germinate.resource.enums.UserType;
import jhi.germinate.server.*;
import jhi.germinate.server.resource.ContextResource;
import jhi.germinate.server.util.*;
import org.jooq.Condition;
import org.jooq.DSLContext;
import org.jooq.impl.DSL;

import java.sql.*;
import java.util.*;

import static jhi.germinate.server.database.codegen.tables.Climates.CLIMATES;
import static jhi.germinate.server.database.codegen.tables.Germinatebase.GERMINATEBASE;
import static jhi.germinate.server.database.codegen.tables.Groups.GROUPS;
import static jhi.germinate.server.database.codegen.tables.Imagetags.IMAGETAGS;
import static jhi.germinate.server.database.codegen.tables.Phenotypes.PHENOTYPES;

/**
 * COUSIN: the template of the image import (CousinImageImporter), made when downloaded with the lists of the database:
 * the IMAGES sheet (Type, Item, File, Description, Tags, Reference image, Date) and hidden sheets with the germplasm,
 * traits, climates, groups (those the user can see) and tags. Type a list; Item a list of the items of its type (typing
 * filters it in recent Excel), any value accepted, red when it is not one of them; Tags the tags, any value accepted;
 * Reference image Yes/No; Date text, red when it is not YYYY-MM-DD.
 */
@Path("import/template-file/images")
@Secured
public class CousinImageTemplateResource extends ContextResource
{
	private static final int      ROWS    = 2000;
	private static final String[] HEADERS = {"Type", "Item", "File", "Description", "Tags", "Reference image", "Date"};
	private static final int[]    WIDTHS  = {14, 34, 32, 40, 28, 16, 13};

	@GET
	@Produces("application/vnd.openxmlformats-officedocument.spreadsheetml.sheet")
	@Secured(UserType.DATA_CURATOR)
	public Response getTemplate()
			throws SQLException
	{
		AuthenticationFilter.UserDetails userDetails = (AuthenticationFilter.UserDetails) securityContext.getUserPrincipal();

		List<String[]> germplasm = new ArrayList<>();
		List<String[]> traits = new ArrayList<>();
		List<String[]> climates = new ArrayList<>();
		List<String[]> groups = new ArrayList<>();
		List<String[]> tags = new ArrayList<>();

		try (Connection conn = Database.getConnection())
		{
			DSLContext context = Database.getContext(conn);
			context.select(GERMINATEBASE.NAME).from(GERMINATEBASE).where(GERMINATEBASE.NAME.isNotNull()).orderBy(GERMINATEBASE.NAME)
				   .forEach(r -> germplasm.add(new String[]{r.value1()}));
			context.select(PHENOTYPES.NAME, PHENOTYPES.SHORT_NAME).from(PHENOTYPES).orderBy(PHENOTYPES.NAME)
				   .forEach(r -> traits.add(new String[]{r.value1(), r.value2()}));
			context.select(CLIMATES.NAME, CLIMATES.SHORT_NAME).from(CLIMATES).orderBy(CLIMATES.NAME)
				   .forEach(r -> climates.add(new String[]{r.value1(), r.value2()}));

			// The groups the user can see: public ones, their own; administrators: all. A name once
			Condition visible = userDetails != null && userDetails.isAtLeast(UserType.ADMIN)
				? DSL.trueCondition()
				: GROUPS.VISIBILITY.eq(true).or(GROUPS.CREATED_BY.eq(userDetails == null ? -1 : userDetails.getId()));
			context.selectDistinct(GROUPS.NAME).from(GROUPS).where(visible).and(GROUPS.NAME.isNotNull()).orderBy(GROUPS.NAME)
				   .forEach(r -> groups.add(new String[]{r.value1()}));
			context.select(IMAGETAGS.TAG_NAME).from(IMAGETAGS).orderBy(IMAGETAGS.TAG_NAME)
				   .forEach(r -> tags.add(new String[]{r.value1()}));
		}

		StreamingOutput output = os -> write(os, germplasm, traits, climates, groups, tags);

		return Response.ok(output)
					   .type("application/vnd.openxmlformats-officedocument.spreadsheetml.sheet")
					   .header("content-disposition", "attachment;filename=images.xlsx")
					   .build();
	}

	/** The template: the lists of the germplasm, traits and climates (name, short name), groups and tags */
	public static void write(java.io.OutputStream os, List<String[]> germplasm, List<String[]> traits, List<String[]> climates, List<String[]> groups, List<String[]> tags)
			throws java.io.IOException
	{
		String after = "<autoFilter ref=\"A1:G" + ROWS + "\"/>"
			// Red: an item not found for its type; a date not in YYYY-MM-DD
			+ CousinXlsx.conditional("B2:B" + ROWS, CousinXlsx.DXF_RED, 1, "AND($A2<>\"\",$B2<>\"\",COUNTIF(INDIRECT($A2&\"_ALL\"),$B2)=0)")
			+ CousinXlsx.conditional("G2:G" + ROWS, CousinXlsx.DXF_RED, 2, "AND($G2<>\"\",OR(LEN($G2)<>10,MID($G2,5,1)<>\"-\",MID($G2,8,1)<>\"-\",ISERROR(DATEVALUE($G2))))")
			// Yellow: a row with a type needs an item and a file
			+ CousinXlsx.conditional("B2:C" + ROWS, CousinXlsx.DXF_YELLOW, 3, "AND($A2<>\"\",B2=\"\")")
			+ "<dataValidations count=\"4\">"
			+ CousinXlsx.listValidation("A2:A" + ROWS, "LISTS!$A$1:$A$4", true, "Type", "Germplasm, Trait, Climate or Group")
			+ CousinXlsx.listValidation("B2:B" + ROWS, "INDIRECT($A2)", false, null, null)
			+ CousinXlsx.listValidation("E2:E" + ROWS, "Tags", false, null, null)
			+ CousinXlsx.listValidation("F2:F" + ROWS, "LISTS!$B$1:$B$2", true, "Reference image", "Yes or No")
			+ "</dataValidations>";

		List<CousinXlsx.Sheet> sheets = List.of(
			new CousinXlsx.Sheet("IMAGES", false, CousinXlsx.inputSheet(HEADERS, WIDTHS, Set.of(6), true, after)),
			new CousinXlsx.Sheet("GERMPLASM", true, CousinXlsx.listSheet(new String[]{"Name"}, germplasm)),
			new CousinXlsx.Sheet("TRAITS", true, CousinXlsx.listSheet(new String[]{"Name", "Short name"}, traits)),
			new CousinXlsx.Sheet("CLIMATES", true, CousinXlsx.listSheet(new String[]{"Name", "Short name"}, climates)),
			new CousinXlsx.Sheet("GROUPS", true, CousinXlsx.listSheet(new String[]{"Name"}, groups)),
			new CousinXlsx.Sheet("TAGS", true, CousinXlsx.listSheet(new String[]{"Tag"}, tags)),
			new CousinXlsx.Sheet("LISTS", true, CousinXlsx.listSheet(null, List.of(
				new String[]{"Germplasm", "Yes"}, new String[]{"Trait", "No"}, new String[]{"Climate"}, new String[]{"Group"})))
		);
		List<String[]> names = List.of(
			new String[]{"_xlnm._FilterDatabase", "IMAGES!$A$1:$G$" + ROWS, "0"},
			new String[]{"Climate", "CLIMATES!$A$2:$A$" + CousinXlsx.last(climates.size())},
			new String[]{"Climate_ALL", "CLIMATES!$A$2:$B$" + CousinXlsx.last(climates.size())},
			new String[]{"Germplasm", "GERMPLASM!$A$2:$A$" + CousinXlsx.last(germplasm.size())},
			new String[]{"Germplasm_ALL", "GERMPLASM!$A$2:$A$" + CousinXlsx.last(germplasm.size())},
			new String[]{"Group", "GROUPS!$A$2:$A$" + CousinXlsx.last(groups.size())},
			new String[]{"Group_ALL", "GROUPS!$A$2:$A$" + CousinXlsx.last(groups.size())},
			new String[]{"Tags", "TAGS!$A$2:$A$" + CousinXlsx.last(tags.size())},
			new String[]{"Trait", "TRAITS!$A$2:$A$" + CousinXlsx.last(traits.size())},
			new String[]{"Trait_ALL", "TRAITS!$A$2:$B$" + CousinXlsx.last(traits.size())}
		);

		CousinXlsx.write(os, sheets, names);
	}
}
