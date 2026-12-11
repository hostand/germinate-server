package jhi.germinate.server.resource.germplasm;

import jakarta.annotation.security.PermitAll;
import jakarta.ws.rs.*;
import jakarta.ws.rs.core.MediaType;
import jhi.germinate.server.Database;
import jhi.germinate.server.util.Secured;
import org.jooq.DSLContext;
import org.jooq.impl.DSL;

import java.sql.*;
import java.util.*;

/**
 * COUSIN: the MCPD descriptors, ex-situ and in-situ (table mcpddescriptors of the migration V4.26.12.08.200): name and
 * description of each for ex-situ and for in-situ germplasm, its value type, whether it takes several values (";"), and
 * for the coded ones the codes of its table with their descriptions, sorted by code.
 * <p>
 * Read from the database only (no texts in the code). The tables have no jOOQ classes, hence the plain names. A missing
 * code table gives an empty list of codes instead of an error.
 */
@Path("germplasm/mcpd/descriptors")
@Secured
@PermitAll
public class GermplasmMcpdDescriptorsResource
{
	// Code table -> column holding the description of a code
	private static final Map<String, String> CODE_NAME_COLUMNS = new HashMap<>();

	static
	{
		CODE_NAME_COLUMNS.put("biologicalstatus", "sampstat");
		CODE_NAME_COLUMNS.put("collectingsources", "collsrc");
		CODE_NAME_COLUMNS.put("storage", "storage");
		CODE_NAME_COLUMNS.put("siteprotection", "siteprot");
		CODE_NAME_COLUMNS.put("populationsource", "popsrc");
		CODE_NAME_COLUMNS.put("consaction", "consaction");
		CODE_NAME_COLUMNS.put("mlsstatus", "description");
		CODE_NAME_COLUMNS.put("conservation", "conservation");
	}

	@GET
	@Consumes(MediaType.APPLICATION_JSON)
	@Produces(MediaType.APPLICATION_JSON)
	public List<McpdDescriptor> getMcpdDescriptors()
		throws SQLException
	{
		try (Connection conn = Database.getConnection())
		{
			DSLContext context = Database.getContext(conn);

			List<McpdDescriptor> result = context.select(
													 DSL.field(DSL.name("code"), String.class).as("code"),
													 DSL.field(DSL.name("position"), Integer.class).as("position"),
													 DSL.field(DSL.name("scope"), String.class).as("scope"),
													 DSL.field(DSL.name("value_type"), String.class).as("valueType"),
													 DSL.field(DSL.name("code_table"), String.class).as("codeTable"),
													 DSL.field(DSL.name("multiple"), Boolean.class).as("multiple"),
													 DSL.field(DSL.name("name_exsitu"), String.class).as("nameExsitu"),
													 DSL.field(DSL.name("description_exsitu"), String.class).as("descriptionExsitu"),
													 DSL.field(DSL.name("name_insitu"), String.class).as("nameInsitu"),
													 DSL.field(DSL.name("description_insitu"), String.class).as("descriptionInsitu"),
													 DSL.field(DSL.name("standard"), String.class).as("standard"))
												 .from(DSL.table(DSL.name("mcpddescriptors")))
												 .orderBy(DSL.field(DSL.name("position")))
												 .fetchInto(McpdDescriptor.class);

			Map<String, List<McpdCode>> codesByTable = new HashMap<>();
			for (McpdDescriptor descriptor : result)
			{
				String table = descriptor.getCodeTable();
				if (table == null)
					continue;
				descriptor.setCodes(codesByTable.computeIfAbsent(table, t -> getCodes(context, t)));
			}

			return result;
		}
	}

	private static List<McpdCode> getCodes(DSLContext context, String table)
	{
		String nameColumn = CODE_NAME_COLUMNS.get(table);
		if (nameColumn == null)
			return new ArrayList<>();

		try
		{
			List<McpdCode> codes = new ArrayList<>();
			context.select(DSL.field(DSL.name("id")), DSL.field(DSL.name(nameColumn), String.class))
				   .from(DSL.table(DSL.name(table)))
				   .orderBy(DSL.field(DSL.name("id")))
				   .forEach(r -> codes.add(new McpdCode(String.valueOf(r.value1()), r.value2())));
			return codes;
		}
		catch (Exception e)
		{
			// The table doesn't exist (yet)
			return new ArrayList<>();
		}
	}

	@lombok.Getter
	@lombok.Setter
	public static class McpdDescriptor
	{
		private String         code;
		private Integer        position;
		/** B both, E ex-situ, I in-situ */
		private String         scope;
		private String         valueType;
		private String         codeTable;
		private Boolean        multiple;
		private String         nameExsitu;
		private String         descriptionExsitu;
		private String         nameInsitu;
		private String         descriptionInsitu;
		private String         standard;
		private List<McpdCode> codes;
	}

	@lombok.Getter
	@lombok.Setter
	@lombok.NoArgsConstructor
	@lombok.AllArgsConstructor
	public static class McpdCode
	{
		/** The code, as text (numbers for most tables, E/I for conservation) */
		private String code;
		private String name;
	}
}
