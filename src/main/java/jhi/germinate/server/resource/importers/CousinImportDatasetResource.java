package jhi.germinate.server.resource.importers;

import jakarta.ws.rs.*;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.core.MediaType;
import jhi.germinate.resource.ViewUserDetailsType;
import jhi.germinate.resource.enums.UserType;
import jhi.germinate.server.*;
import jhi.germinate.server.resource.ContextResource;
import jhi.germinate.server.util.*;
import org.jooq.*;
import org.jooq.Record;
import org.jooq.impl.DSL;

import java.sql.*;
import java.util.*;

import static jhi.germinate.server.database.codegen.tables.Countries.COUNTRIES;
import static jhi.germinate.server.database.codegen.tables.Datasets.DATASETS;
import static jhi.germinate.server.database.codegen.tables.Institutions.INSTITUTIONS;
import static jhi.germinate.server.database.codegen.tables.Experiments.EXPERIMENTS;
import static jhi.germinate.server.database.codegen.tables.Trialsetup.TRIALSETUP;

/**
 * COUSIN: what the upload page needs for the dataset of an upload (CousinDatasetUpload): the datasets of a type the
 * user can add to, the uploader (a collaborator of the dataset, from Gatekeeper), whether a dataset name is taken.
 */
@Path("import/datasets")
@Secured(UserType.DATA_CURATOR)
public class CousinImportDatasetResource extends ContextResource
{
	/** The dataset type of an upload type (those given a dataset on the page) */
	public static Integer datasettypeOf(String type)
	{
		if (type == null)
			return null;
		return switch (type)
		{
			case "pedigree" -> 7;
			case "trial" -> 3;
			case "climate" -> 5;
			case "genotype" -> 1;
			default -> null;
		};
	}

	/** The dataset type of a list of the page: also those of the GeoTIFFs, stored without an import job */
	private static Integer listedTypeOf(String type)
	{
		return switch (type)
		{
			case "geotiff-climate" -> CousinGeotiff.TYPE_CLIMATE;
			case "geotiff-trial", "shapefile" -> CousinGeotiff.TYPE_TRIALS;
			default -> datasettypeOf(type);
		};
	}

	public static CousinDatasetUpload.Uploader uploader(AuthenticationFilter.UserDetails userDetails)
	{
		return uploader(userDetails.getId());
	}

	/** The person of a user from Gatekeeper (name, e-mail, institution) */
	public static CousinDatasetUpload.Uploader uploader(Integer userId)
	{
		CousinDatasetUpload.Uploader result = new CousinDatasetUpload.Uploader();
		result.userId = userId;
		try
		{
			ViewUserDetailsType user = userId == null ? null : GatekeeperClient.getUser(userId);
			if (user != null)
			{
				result.fullName = user.getFullName();
				result.email = user.getEmailAddress();
				result.institution = user.getName();
				result.institutionAcronym = user.getAcronym();
				result.institutionAddress = user.getAddress();
			}
		}
		catch (Exception e)
		{
			e.printStackTrace();
		}
		return result;
	}

	@GET
	@Path("/{type}")
	@Produces(MediaType.APPLICATION_JSON)
	public Map<String, Object> getDatasets(@PathParam("type") String type)
			throws SQLException
	{
		AuthenticationFilter.UserDetails userDetails = (AuthenticationFilter.UserDetails) securityContext.getUserPrincipal();
		Integer datasettypeId = listedTypeOf(type);
		if (datasettypeId == null)
			throw new BadRequestException();

		// The shapefile of the plots: the trials with the rows and columns of their plots only, those that have one already
		boolean shapefile = "shapefile".equals(type);
		List<Map<String, Object>> datasets = new ArrayList<>();
		try (Connection conn = Database.getConnection())
		{
			DSLContext context = Database.getContext(conn);
			context.select(DATASETS.ID, DATASETS.NAME, DATASETS.DESCRIPTION, DATASETS.DATASET_STATE_ID, DATASETS.CREATED_BY, EXPERIMENTS.EXPERIMENT_NAME)
				   .from(DATASETS)
				   .leftJoin(EXPERIMENTS).on(EXPERIMENTS.ID.eq(DATASETS.EXPERIMENT_ID))
				   .where(CousinDatasetUpload.appendable(datasettypeId, userDetails.getId(), userDetails.isAtLeast(UserType.ADMIN)))
				   .orderBy(DATASETS.NAME)
				   .forEach(r -> {
					   Map<String, Object> d = new LinkedHashMap<>();
					   d.put("datasetId", r.get(DATASETS.ID));
					   d.put("datasetName", r.get(DATASETS.NAME));
					   d.put("datasetDescription", r.get(DATASETS.DESCRIPTION));
					   d.put("datasetStateId", r.get(DATASETS.DATASET_STATE_ID));
					   d.put("experimentName", r.get(EXPERIMENTS.EXPERIMENT_NAME));
					   d.put("createdByMe", Objects.equals(r.get(DATASETS.CREATED_BY), userDetails.getId()));
					   if (shapefile)
					   {
						   d.put("plots", context.fetchCount(TRIALSETUP, TRIALSETUP.DATASET_ID.eq(r.get(DATASETS.ID)).and(TRIALSETUP.TRIAL_ROW.isNotNull()).and(TRIALSETUP.TRIAL_COLUMN.isNotNull())));
						   d.put("shapefile", CousinShapefile.of(context, r.get(DATASETS.ID)).stream().map(s -> s.getName()).findFirst().orElse(null));
					   }
					   datasets.add(d);
				   });
		}

		// Genotype: the marker types there are (the type of the new markers of an Excel or text file)
		List<String> markerTypes = null;
		if (datasettypeId == 1)
		{
			try (Connection conn = Database.getConnection())
			{
				markerTypes = Database.getContext(conn).selectDistinct(jhi.germinate.server.database.codegen.tables.Markertypes.MARKERTYPES.DESCRIPTION)
									  .from(jhi.germinate.server.database.codegen.tables.Markertypes.MARKERTYPES)
									  .orderBy(jhi.germinate.server.database.codegen.tables.Markertypes.MARKERTYPES.DESCRIPTION)
									  .fetch(jhi.germinate.server.database.codegen.tables.Markertypes.MARKERTYPES.DESCRIPTION);
			}
		}

		CousinDatasetUpload.Uploader me = uploader(userDetails);
		Map<String, Object> uploader = new LinkedHashMap<>();
		uploader.put("fullName", me.fullName);
		uploader.put("email", me.email);
		uploader.put("institution", me.institution);
		uploader.put("institutionAddress", me.institutionAddress);
		// Gatekeeper has no country for institutions: that of the institution of this database with its name or acronym
		// (the one the import links the uploader to)
		if (!StringUtils.isEmpty(me.institution) || !StringUtils.isEmpty(me.institutionAcronym))
		{
			try (Connection conn = Database.getConnection())
			{
				DSLContext context = Database.getContext(conn);
				// The same institution the import links the uploader to (by name first, see matchInstitution)
				jhi.germinate.server.database.codegen.tables.records.InstitutionsRecord found = CousinDatasetUpload.matchInstitution(context, me.institution, me.institutionAcronym);
				Record r = found == null ? null : context.select(INSTITUTIONS.ID, INSTITUTIONS.ADDRESS, COUNTRIES.ID, COUNTRIES.COUNTRY_CODE2, COUNTRIES.COUNTRY_NAME)
								  .from(INSTITUTIONS)
								  .leftJoin(COUNTRIES).on(COUNTRIES.ID.eq(INSTITUTIONS.COUNTRY_ID))
								  .where(INSTITUTIONS.ID.eq(found.getId()))
								  .fetchAny();
				if (r != null)
				{
					uploader.put("institutionId", r.get(INSTITUTIONS.ID));
					if (StringUtils.isEmpty(me.institutionAddress))
						uploader.put("institutionAddress", r.get(INSTITUTIONS.ADDRESS));
					uploader.put("countryId", r.get(COUNTRIES.ID));
					uploader.put("countryCode2", r.get(COUNTRIES.COUNTRY_CODE2));
					uploader.put("countryName", r.get(COUNTRIES.COUNTRY_NAME));
				}
			}
		}

		Map<String, Object> result = new LinkedHashMap<>();
		result.put("datasets", datasets);
		result.put("uploader", uploader);
		if (markerTypes != null)
			result.put("markerTypes", markerTypes);
		return result;
	}

	@POST
	@Path("/name-check")
	@Consumes(MediaType.APPLICATION_JSON)
	@Produces(MediaType.APPLICATION_JSON)
	public Map<String, Boolean> checkName(Map<String, String> body)
			throws SQLException
	{
		String name = body == null ? null : body.get("name");
		try (Connection conn = Database.getConnection())
		{
			return Map.of("exists", CousinDatasetUpload.nameExists(Database.getContext(conn), name));
		}
	}
}
