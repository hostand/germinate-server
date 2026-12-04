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
 * COUSIN: the coded MCPD/CWRI descriptors and the descriptions of their codes, read from their code tables, for the
 * passport page to show "<code> - <description>" and to offer the codes while editing.
 * <p>
 * The answer is keyed by descriptor: sampstat (biologicalstatus), collsrc (collectingsources), storage (storage),
 * siteprot (siteprotection), popsrc (populationsource) and consaction (consaction), each a list of { code, name } sorted
 * by code. storage comes from the migration V4.26.12.01.400 and the last three from V4.26.12.01.300: they have no jOOQ
 * classes, hence the plain names. A missing table gives an empty list instead of an error.
 */
@Path("germplasm/mcpdcodes")
@Secured
@PermitAll
public class GermplasmMcpdCodesResource
{
	// Descriptor -> code table and the column holding the description
	private static final String[][] DOMAINS = {
		{"sampstat", "biologicalstatus", "sampstat"},
		{"collsrc", "collectingsources", "collsrc"},
		{"storage", "storage", "storage"},
		{"siteprot", "siteprotection", "siteprot"},
		{"popsrc", "populationsource", "popsrc"},
		{"consaction", "consaction", "consaction"}
	};

	@GET
	@Consumes(MediaType.APPLICATION_JSON)
	@Produces(MediaType.APPLICATION_JSON)
	public Map<String, List<McpdCode>> getMcpdCodes()
		throws SQLException
	{
		Map<String, List<McpdCode>> result = new LinkedHashMap<>();

		try (Connection conn = Database.getConnection())
		{
			DSLContext context = Database.getContext(conn);

			for (String[] domain : DOMAINS)
			{
				List<McpdCode> codes;
				try
				{
					codes = context.select(DSL.field(DSL.name("id"), Integer.class).as("code"), DSL.field(DSL.name(domain[2]), String.class).as("name"))
								   .from(DSL.table(DSL.name(domain[1])))
								   .orderBy(DSL.field(DSL.name("id")))
								   .fetchInto(McpdCode.class);
				}
				catch (Exception e)
				{
					// The table doesn't exist (yet)
					codes = new ArrayList<>();
				}
				result.put(domain[0], codes);
			}
		}

		return result;
	}

	public static class McpdCode
	{
		private Integer code;
		private String  name;

		public Integer getCode()
		{
			return code;
		}

		public void setCode(Integer code)
		{
			this.code = code;
		}

		public String getName()
		{
			return name;
		}

		public void setName(String name)
		{
			this.name = name;
		}
	}
}
