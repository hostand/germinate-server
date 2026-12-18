package jhi.germinate.server.resource.germplasm;

import jakarta.annotation.security.PermitAll;
import jakarta.servlet.http.*;
import jakarta.ws.rs.*;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.core.Context;
import jakarta.ws.rs.core.*;
import jhi.germinate.server.*;
import jhi.germinate.server.util.*;
import org.jooq.*;
import org.jooq.Record;
import org.jooq.impl.DSL;

import java.sql.*;
import java.util.*;

/**
 * COUSIN: the pedigree around a germplasm in one pedigree dataset (the one asked for, else the newest with relations of
 * this germplasm), for the pedigree chart: its ancestors and its progeny up to a number of generations, each relation
 * once. Also the relations between an ancestor and a descendant (a backcross to a parent).
 */
@Path("germplasm/{germplasmId}/pedigree/tree")
@Secured
@PermitAll
public class GermplasmPedigreeTreeResource
{
	private static final int LEVELS_MAX    = 3;
	/** No more relations than this per direction: a germplasm behind a whole collection */
	private static final int RELATIONS_MAX = 2000;

	@Context
	protected SecurityContext    securityContext;
	@Context
	protected HttpServletRequest req;

	@GET
	@Produces(MediaType.APPLICATION_JSON)
	public Response getTree(@PathParam("germplasmId") Integer germplasmId, @QueryParam("datasetId") Integer datasetId, @QueryParam("levels") Integer levels)
			throws SQLException
	{
		List<Integer> available = AuthorizationFilter.getDatasetIds(req, (AuthenticationFilter.UserDetails) securityContext.getUserPrincipal(), "pedigree", true);

		Map<String, Object> result = new LinkedHashMap<>();
		result.put("datasets", new ArrayList<>());
		result.put("datasetId", null);
		result.put("germplasm", new ArrayList<>());
		result.put("relations", new ArrayList<>());
		result.put("truncated", false);

		if (germplasmId == null || CollectionUtils.isEmpty(available))
			return Response.ok(result).build();

		int depth = levels == null ? LEVELS_MAX : Math.max(1, Math.min(LEVELS_MAX, levels));

		try (Connection conn = Database.getConnection())
		{
			DSLContext context = Database.getContext(conn);

			// The datasets with relations of this germplasm, the newest first
			List<Map<String, Object>> datasets = context.fetch("SELECT d.`id`, d.`name` FROM `datasets` d WHERE d.`id` IN ({1}) AND EXISTS "
					+ "(SELECT 1 FROM `pedigrees` p WHERE p.`dataset_id` = d.`id` AND (p.`germinatebase_id` = {0} OR p.`parent_id` = {0})) ORDER BY d.`created_on` DESC, d.`id` DESC",
					DSL.val(germplasmId), list(available)).map(r -> {
				Map<String, Object> dataset = new LinkedHashMap<>();
				dataset.put("datasetId", r.get(0, Integer.class));
				dataset.put("datasetName", r.get(1, String.class));
				return dataset;
			});
			result.put("datasets", datasets);

			if (datasets.isEmpty())
				return Response.ok(result).build();

			Integer chosen = datasets.stream().map(d -> (Integer) d.get("datasetId")).filter(id -> id.equals(datasetId)).findFirst().orElse((Integer) datasets.get(0).get("datasetId"));
			result.put("datasetId", chosen);

			// Parent-child: its type and descriptions
			Map<String, Map<String, Object>> relations = new LinkedHashMap<>();
			Set<Integer> ancestors = new LinkedHashSet<>();
			Set<Integer> progeny = new LinkedHashSet<>();
			boolean truncated = walk(context, chosen, germplasmId, depth, true, ancestors, relations);
			truncated |= walk(context, chosen, germplasmId, depth, false, progeny, relations);
			if (!ancestors.isEmpty() && !progeny.isEmpty())
				context.fetch(SELECT + "p.`parent_id` IN ({1}) AND p.`germinatebase_id` IN ({2}) ORDER BY p.`id`", DSL.val(chosen), list(ancestors), list(progeny)).forEach(r -> add(relations, r));

			Set<Integer> all = new LinkedHashSet<>(List.of(germplasmId));
			all.addAll(ancestors);
			all.addAll(progeny);
			result.put("germplasm", context.fetch("SELECT g.`id`, g.`name`, g.`number` FROM `germinatebase` g WHERE g.`id` IN ({0})", list(all)).map(r -> {
				Map<String, Object> germplasm = new LinkedHashMap<>();
				germplasm.put("germplasmId", r.get(0, Integer.class));
				germplasm.put("germplasmName", r.get(1, String.class));
				germplasm.put("germplasmNumber", r.get(2, String.class));
				return germplasm;
			}));
			result.put("relations", new ArrayList<>(relations.values()));
			result.put("truncated", truncated);

			return Response.ok(result).build();
		}
	}

	private static final String SELECT = "SELECT p.`parent_id`, p.`germinatebase_id`, p.`relationship_type`, p.`relationship_description` FROM `pedigrees` p WHERE p.`dataset_id` = {0} AND p.`parent_id` <> p.`germinatebase_id` AND ";

	/** Generation by generation, up (the parents) or down (the children); true when there were more than the most taken */
	private static boolean walk(DSLContext context, Integer datasetId, Integer start, int depth, boolean up, Set<Integer> found, Map<String, Map<String, Object>> relations)
	{
		Set<Integer> generation = new LinkedHashSet<>(List.of(start));
		int taken = 0;

		for (int level = 0; level < depth && !generation.isEmpty(); level++)
		{
			int left = RELATIONS_MAX - taken;
			Result<Record> rows = context.fetch(SELECT + (up ? "p.`germinatebase_id`" : "p.`parent_id`") + " IN ({1}) ORDER BY p.`id` LIMIT {2}", DSL.val(datasetId), list(generation), DSL.inline(left + 1));
			boolean more = rows.size() > left;
			Set<Integer> next = new LinkedHashSet<>();

			for (Record r : rows.subList(0, Math.min(left, rows.size())))
			{
				add(relations, r);
				Integer other = r.get(up ? 0 : 1, Integer.class);
				if (!other.equals(start) && found.add(other))
					next.add(other);
			}

			if (more)
				return true;
			taken += rows.size();
			generation = next;
		}

		return false;
	}

	/** Each pair once: the parent known as female or male over "other", the descriptions together */
	private static void add(Map<String, Map<String, Object>> relations, Record r)
	{
		Integer parentId = r.get(0, Integer.class);
		Integer childId = r.get(1, Integer.class);
		String type = r.get(2, String.class);
		String description = r.get(3, String.class);

		Map<String, Object> relation = relations.computeIfAbsent(parentId + "-" + childId, k -> {
			Map<String, Object> created = new LinkedHashMap<>();
			created.put("parentId", parentId);
			created.put("childId", childId);
			created.put("types", new TreeSet<String>());
			created.put("descriptions", new LinkedHashSet<String>());
			return created;
		});

		@SuppressWarnings("unchecked") Set<String> types = (Set<String>) relation.get("types");
		@SuppressWarnings("unchecked") Set<String> descriptions = (Set<String>) relation.get("descriptions");
		if ("F".equals(type) || "M".equals(type))
			types.add(type);
		if (!StringUtils.isEmpty(description) && !description.isBlank())
			descriptions.add(description.trim());
	}

	private static QueryPart list(Collection<Integer> ids)
	{
		return DSL.list(ids.stream().map(DSL::val).toList());
	}
}
