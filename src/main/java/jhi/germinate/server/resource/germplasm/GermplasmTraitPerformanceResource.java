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
import java.util.stream.Collectors;

/**
 * COUSIN: where a germplasm stands among the others in each numeric trait: its mean, and the spread of the means of all
 * the germplasm measured for that trait (means against means, not against single observations). In the trials datasets
 * the user may see, or in one of them. The categorical traits are left out (a mean of categories says little).
 */
@Path("germplasm/{germplasmId}/stats/trait/performance")
@Secured
@PermitAll
public class GermplasmTraitPerformanceResource
{
	/** Up to this number of germplasm per trait their means are sent one by one, above it only their spread */
	private static final int MEANS_MAX = 100;

	private static final String NUMBER = "'^[[:space:]]*[-+]?[0-9]+([.][0-9]+)?([eE][-+]?[0-9]+)?[[:space:]]*$'";

	@Context
	protected SecurityContext    securityContext;
	@Context
	protected HttpServletRequest req;

	@GET
	@Produces(MediaType.APPLICATION_JSON)
	public Response getPerformance(@PathParam("germplasmId") Integer germplasmId, @QueryParam("datasetId") Integer datasetId)
			throws SQLException
	{
		List<Integer> available = AuthorizationFilter.getDatasetIds(req, (AuthenticationFilter.UserDetails) securityContext.getUserPrincipal(), "trials", true);

		Map<String, Object> result = new LinkedHashMap<>();
		result.put("datasets", new ArrayList<>());
		result.put("traits", new ArrayList<>());
		result.put("germplasmCompared", 0);

		if (germplasmId == null || CollectionUtils.isEmpty(available))
			return Response.ok(result).build();

		try (Connection conn = Database.getConnection())
		{
			DSLContext context = Database.getContext(conn);

			// The datasets with a number of this germplasm in a numeric trait: the choices
			List<Map<String, Object>> datasets = context.fetch("SELECT DISTINCT d.`id`, d.`name` FROM `trialsetup` ts JOIN `phenotypedata` pd ON pd.`trialsetup_id` = ts.`id` "
					+ "JOIN `phenotypes` p ON p.`id` = pd.`phenotype_id` JOIN `datasets` d ON d.`id` = ts.`dataset_id` "
					+ "WHERE ts.`germinatebase_id` = {0} AND p.`datatype` = 'numeric' AND pd.`phenotype_value` REGEXP " + NUMBER + " AND ts.`dataset_id` IN ({1}) ORDER BY d.`name`, d.`id`",
					DSL.val(germplasmId), inline(available)).map(r -> {
				Map<String, Object> dataset = new LinkedHashMap<>();
				dataset.put("datasetId", r.get(0, Integer.class));
				dataset.put("datasetName", r.get(1, String.class));
				return dataset;
			});
			result.put("datasets", datasets);

			List<Integer> chosen = datasetId == null ? available : available.stream().filter(datasetId::equals).toList();
			if (datasets.isEmpty() || chosen.isEmpty())
				return Response.ok(result).build();

			// The mean of every germplasm in each numeric trait this one was measured for
			Result<Record> rows = context.fetch("SELECT pd.`phenotype_id`, ts.`germinatebase_id`, g.`name`, COUNT(*), AVG(CAST(TRIM(pd.`phenotype_value`) AS DOUBLE)) "
					+ "FROM `phenotypedata` pd JOIN `trialsetup` ts ON ts.`id` = pd.`trialsetup_id` JOIN `germinatebase` g ON g.`id` = ts.`germinatebase_id` "
					+ "WHERE ts.`dataset_id` IN ({1}) AND pd.`phenotype_value` REGEXP " + NUMBER + " AND pd.`phenotype_id` IN ("
					+ "SELECT x.`id` FROM (SELECT DISTINCT p.`id` FROM `trialsetup` t2 JOIN `phenotypedata` pd2 ON pd2.`trialsetup_id` = t2.`id` JOIN `phenotypes` p ON p.`id` = pd2.`phenotype_id` "
					+ "WHERE t2.`germinatebase_id` = {0} AND p.`datatype` = 'numeric' AND pd2.`phenotype_value` REGEXP " + NUMBER + " AND t2.`dataset_id` IN ({1})) x) "
					+ "GROUP BY pd.`phenotype_id`, ts.`germinatebase_id`, g.`name`",
					DSL.val(germplasmId), inline(chosen));

			Map<Integer, List<Record>> perTrait = rows.stream().collect(Collectors.groupingBy(r -> r.get(0, Integer.class)));
			if (perTrait.isEmpty())
				return Response.ok(result).build();

			List<Map<String, Object>> traits = new ArrayList<>();
			context.fetch("SELECT p.`id`, p.`name`, p.`short_name`, u.`unit_abbreviation` FROM `phenotypes` p LEFT JOIN `units` u ON u.`id` = p.`unit_id` WHERE p.`id` IN ({0}) ORDER BY p.`name`, p.`id`", inline(perTrait.keySet()))
				   .forEach(t -> {
					   Map<String, Object> trait = new LinkedHashMap<>();
					   trait.put("traitId", t.get(0, Integer.class));
					   trait.put("traitName", t.get(1, String.class));
					   trait.put("traitNameShort", t.get(2, String.class));
					   trait.put("unit", t.get(3, String.class));
					   addPosition(trait, perTrait.get(t.get(0, Integer.class)), germplasmId);
					   traits.add(trait);
				   });

			result.put("traits", traits);
			result.put("germplasmCompared", rows.stream().map(r -> r.get(1, Integer.class)).distinct().count());
			return Response.ok(result).build();
		}
	}

	private static void addPosition(Map<String, Object> trait, List<Record> rows, Integer germplasmId)
	{
		Record own = rows.stream().filter(r -> germplasmId.equals(r.get(1, Integer.class))).findFirst().orElseThrow();
		double mean = own.get(4, Double.class);
		double[] means = rows.stream().mapToDouble(r -> r.get(4, Double.class)).sorted().toArray();

		trait.put("count", own.get(3, Integer.class));
		trait.put("mean", mean);
		trait.put("min", means[0]);
		trait.put("q1", quantile(means, 0.25));
		trait.put("median", quantile(means, 0.5));
		trait.put("q3", quantile(means, 0.75));
		trait.put("max", means[means.length - 1]);
		// 1: the highest mean; the same mean, the same rank
		trait.put("rank", 1 + Arrays.stream(means).filter(m -> m > mean).count());
		trait.put("germplasmCount", means.length);

		if (means.length <= MEANS_MAX)
		{
			trait.put("others", rows.stream().filter(r -> r != own).map(r -> {
				Map<String, Object> other = new LinkedHashMap<>();
				other.put("germplasmId", r.get(1, Integer.class));
				other.put("germplasmName", r.get(2, String.class));
				other.put("mean", r.get(4, Double.class));
				return other;
			}).toList());
		}
	}

	/** Between the two nearest values (as the quartiles of the box plots); sorted values */
	private static double quantile(double[] sorted, double share)
	{
		double position = share * (sorted.length - 1);
		int lower = (int) Math.floor(position);
		int upper = (int) Math.ceil(position);
		return sorted[lower] + (sorted[upper] - sorted[lower]) * (position - lower);
	}

	private static QueryPart inline(Collection<Integer> ids)
	{
		return DSL.list(ids.stream().map(DSL::val).toList());
	}
}
