package jhi.germinate.server.resource.germplasm;

import jakarta.ws.rs.*;
import jakarta.ws.rs.core.MediaType;
import jhi.germinate.resource.enums.UserType;
import jhi.germinate.server.Database;
import jhi.germinate.server.resource.ContextResource;
import jhi.germinate.server.util.Secured;
import org.jooq.DSLContext;

import java.sql.*;
import java.util.*;

import static jhi.germinate.server.database.codegen.tables.Attributes.ATTRIBUTES;

/**
 * COUSIN: the additional attributes of germplasm (attributes of target table germinatebase), for the passport page to
 * show the description of an existing attribute when its code is typed: [{ id, name, description, datatype }] sorted by
 * name. With a name several times, the latest one (the one an edit uses, see CousinGermplasmEdit).
 */
@Path("germplasm/attributes")
@Secured(UserType.DATA_CURATOR)
public class GermplasmAttributeListResource extends ContextResource
{
	@GET
	@Produces(MediaType.APPLICATION_JSON)
	public List<Map<String, Object>> getGermplasmAttributes()
		throws SQLException
	{
		try (Connection conn = Database.getConnection())
		{
			DSLContext context = Database.getContext(conn);

			Map<String, Map<String, Object>> byName = new TreeMap<>(String.CASE_INSENSITIVE_ORDER);
			context.selectFrom(ATTRIBUTES)
				   .where(ATTRIBUTES.TARGET_TABLE.eq("germinatebase"))
				   .orderBy(ATTRIBUTES.ID.asc())
				   .forEach(a -> {
					   Map<String, Object> entry = new LinkedHashMap<>();
					   entry.put("id", a.getId());
					   entry.put("name", a.getName());
					   entry.put("description", a.getDescription());
					   entry.put("datatype", a.getDatatype() == null ? null : a.getDatatype().getLiteral());
					   byName.put(a.getName(), entry);
				   });

			return new ArrayList<>(byName.values());
		}
	}
}
