package jhi.germinate.server.resource.templates;

import jakarta.ws.rs.*;
import jakarta.ws.rs.core.*;
import jhi.germinate.resource.enums.UserType;
import jhi.germinate.server.*;
import jhi.germinate.server.resource.ContextResource;
import jhi.germinate.server.util.*;
import org.jooq.DSLContext;
import org.jooq.Field;
import org.jooq.Record;
import org.jooq.impl.DSL;

import java.io.ByteArrayOutputStream;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.sql.*;
import java.util.*;

import static jhi.germinate.server.database.codegen.tables.Usergroupmembers.USERGROUPMEMBERS;
import static jhi.germinate.server.database.codegen.tables.Usergroups.USERGROUPS;

/**
 * COUSIN: the upload templates of trials and climate data (data curators and administrators; the rules: CousinTemplates).
 * <ul>
 * <li>GET template (?datasetType=trials|climate): those seen, the newest change first, with counts;</li>
 * <li>POST template: a new one (TemplateContent);</li>
 * <li>GET template/{id}: with its items, locations and, for who can change it, permissions;</li>
 * <li>PUT template/{id}: all of it again (the type never changes); DELETE template/{id}: its creator and administrators;</li>
 * <li>GET template/{id}/file: its Excel (CousinTemplateExcel);</li>
 * <li>GET template/germplasm-sources: where a germplasm list may come from (all, groups, datasets with their counts);</li>
 * <li>POST template/germplasm-list: a germplasm list as it is now ({ source, sourceId, ids }: the ids of the marked germplasm);</li>
 * <li>GET template/locations: the locations of the trials and climate datasets this user sees (to pick for a template);</li>
 * <li>GET template/recipients: the data curators (id, username, full name, role, institution; no email) and user groups with a data curator (name, description,
 * created on, members) a private template may be given to (the lists of users and groups are for administrators only).</li>
 * </ul>
 */
@Path("template")
@Secured(UserType.DATA_CURATOR)
public class CousinTemplateResource extends ContextResource
{
	@GET
	@Produces(MediaType.APPLICATION_JSON)
	public List<Map<String, Object>> getTemplates(@QueryParam("datasetType") String datasetType)
		throws SQLException
	{
		try (Connection conn = Database.getConnection())
		{
			return CousinTemplates.list(Database.getContext(conn), user(), datasetType);
		}
	}

	@GET
	@Path("/variables")
	@Produces(MediaType.APPLICATION_JSON)
	public Response getVariables(@QueryParam("datasetType") String datasetType, @QueryParam("search") String search, @QueryParam("datatype") String datatype,
								 @QueryParam("page") Integer page,
								 @QueryParam("limit") Integer limit, @QueryParam("id") Integer id)
		throws SQLException
	{
		try (Connection conn = Database.getConnection())
		{
			return CousinTemplates.variables(Database.getContext(conn), datasetType, search, datatype, page, limit, id);
		}
	}

	@GET
	@Path("/germplasm-sources")
	@Produces(MediaType.APPLICATION_JSON)
	public Response getGermplasmSources()
		throws SQLException
	{
		try (Connection conn = Database.getConnection())
		{
			return CousinTemplates.germplasmSources(Database.getContext(conn), user());
		}
	}

	@POST
	@Path("/germplasm-list")
	@Consumes(MediaType.APPLICATION_JSON)
	@Produces(MediaType.APPLICATION_JSON)
	public Response postGermplasmList(CousinTemplates.GermplasmList list)
		throws SQLException
	{
		try (Connection conn = Database.getConnection())
		{
			return CousinTemplates.germplasmList(Database.getContext(conn), user(), list);
		}
	}

	@GET
	@Path("/locations")
	@Produces(MediaType.APPLICATION_JSON)
	public List<Map<String, Object>> getLocations()
		throws SQLException
	{
		List<Integer> datasetIds = new ArrayList<>(AuthorizationFilter.getDatasetIds(req, user(), "trials", false));
		datasetIds.addAll(AuthorizationFilter.getDatasetIds(req, user(), "climate", false));
		try (Connection conn = Database.getConnection())
		{
			return CousinTemplates.datasetLocations(Database.getContext(conn), datasetIds);
		}
	}

	@GET
	@Path("/recipients")
	@Produces(MediaType.APPLICATION_JSON)
	public Map<String, Object> getRecipients()
		throws SQLException
	{
		// Only data curators: the templates are theirs (administrators see them all)
		List<Map<String, Object>> users = new ArrayList<>();
		Set<Integer> curatorIds = new HashSet<>();
		for (jhi.germinate.resource.ViewUserDetailsType u : CousinSystemAccounts.withoutSystemAccounts(GatekeeperClient.getUsers()))
		{
			if (u.getUserType() != UserType.DATA_CURATOR)
				continue;
			curatorIds.add(u.getId());
			Map<String, Object> m = new LinkedHashMap<>();
			m.put("id", u.getId());
			m.put("username", u.getUsername());
			m.put("fullName", u.getFullName());
			m.put("userTypeString", u.getUserTypeString());
			m.put("name", u.getName());
			users.add(m);
		}
		List<Map<String, Object>> groups = new ArrayList<>();
		try (Connection conn = Database.getConnection())
		{
			DSLContext context = Database.getContext(conn);
			Field<Integer> members = DSL.field(DSL.selectCount().from(USERGROUPMEMBERS).where(USERGROUPMEMBERS.USERGROUP_ID.eq(USERGROUPS.ID))).as("members");
			for (Record g : context.select(USERGROUPS.ID, USERGROUPS.NAME, USERGROUPS.DESCRIPTION, USERGROUPS.CREATED_ON, members).from(USERGROUPS).orderBy(USERGROUPS.NAME).fetch())
			{
				// Only groups with a data curator among their members (Registered Users: every user)
				boolean preset = CousinRegisteredUsers.isPreset(context, g.get(USERGROUPS.ID));
				boolean withCurator = preset ? !curatorIds.isEmpty() : !curatorIds.isEmpty() && context.fetchExists(USERGROUPMEMBERS, USERGROUPMEMBERS.USERGROUP_ID.eq(g.get(USERGROUPS.ID)).and(USERGROUPMEMBERS.USER_ID.in(curatorIds)));
				if (!withCurator)
					continue;
				Map<String, Object> m = new LinkedHashMap<>();
				m.put("id", g.get(USERGROUPS.ID));
				m.put("name", g.get(USERGROUPS.NAME));
				m.put("description", g.get(USERGROUPS.DESCRIPTION));
				m.put("createdOn", g.get(USERGROUPS.CREATED_ON));
				// Registered Users: every user, not its rows
				m.put("members", preset ? CousinRegisteredUsers.getMembers().size() : g.get(members));
				groups.add(m);
			}
		}
		return Map.of("users", users, "groups", groups);
	}

	@POST
	@Consumes(MediaType.APPLICATION_JSON)
	@Produces(MediaType.APPLICATION_JSON)
	public Response postTemplate(CousinTemplates.TemplateContent content)
		throws SQLException
	{
		try (Connection conn = Database.getConnection())
		{
			return CousinTemplates.create(Database.getContext(conn), user(), content);
		}
	}

	@GET
	@Path("/{templateId:\\d+}")
	@Produces(MediaType.APPLICATION_JSON)
	public Response getTemplate(@PathParam("templateId") Integer templateId)
		throws SQLException
	{
		try (Connection conn = Database.getConnection())
		{
			return CousinTemplates.get(Database.getContext(conn), user(), templateId);
		}
	}

	@PUT
	@Path("/{templateId:\\d+}")
	@Consumes(MediaType.APPLICATION_JSON)
	@Produces(MediaType.APPLICATION_JSON)
	public Response putTemplate(@PathParam("templateId") Integer templateId, CousinTemplates.TemplateContent content)
		throws SQLException
	{
		try (Connection conn = Database.getConnection())
		{
			return CousinTemplates.update(Database.getContext(conn), user(), templateId, content);
		}
	}

	@DELETE
	@Path("/{templateId:\\d+}")
	@Produces(MediaType.APPLICATION_JSON)
	public Response deleteTemplate(@PathParam("templateId") Integer templateId)
		throws SQLException
	{
		try (Connection conn = Database.getConnection())
		{
			return CousinTemplates.delete(Database.getContext(conn), user(), templateId);
		}
	}

	/** Written before it is sent: an error still gives a status, not a broken file */
	@GET
	@SuppressWarnings("unchecked")
	@Path("/{templateId:\\d+}/file")
	@Produces("application/vnd.openxmlformats-officedocument.spreadsheetml.sheet")
	public Response getTemplateFile(@PathParam("templateId") Integer templateId)
		throws Exception
	{
		Map<String, Object> template;
		try (Connection conn = Database.getConnection())
		{
			DSLContext context = Database.getContext(conn);
			Response found = CousinTemplates.get(context, user(), templateId);
			if (found.getStatus() != Response.Status.OK.getStatusCode())
				return found;
			template = CousinTemplates.read(context, user(), templateId);
			// The germplasm of its list: the choices of Line/Phenotype
			template.put("germplasmNames", CousinTemplates.germplasmNames(context, (Map<String, Object>) template.get("germplasm")));
		}

		ByteArrayOutputStream out = new ByteArrayOutputStream();
		CousinTemplateExcel.write(template, out);
		String name = String.valueOf(template.get("name")).replaceAll("[\\\\/:*?\"<>|\\r\\n]+", "_").strip();
		if (name.isEmpty())
			name = "template";
		String fileName = name + ".xlsx";
		return Response.ok(out.toByteArray())
					   .type("application/vnd.openxmlformats-officedocument.spreadsheetml.sheet")
					   .header("content-disposition", "attachment; filename=\"" + fileName.replaceAll("[^\\x20-\\x7E]", "_") + "\"; filename*=UTF-8''" + URLEncoder.encode(fileName, StandardCharsets.UTF_8).replace("+", "%20"))
					   .build();
	}

	private AuthenticationFilter.UserDetails user()
	{
		return (AuthenticationFilter.UserDetails) securityContext.getUserPrincipal();
	}
}
