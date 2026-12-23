package jhi.germinate.server.util;

import com.google.gson.*;
import jakarta.ws.rs.core.Response;
import jhi.germinate.resource.enums.UserType;
import jhi.germinate.server.AuthenticationFilter;
import org.jooq.*;
import org.jooq.Record;
import org.jooq.impl.*;

import java.math.BigDecimal;
import java.sql.Timestamp;
import java.util.*;

import static jhi.germinate.server.database.codegen.tables.Datasets.DATASETS;
import static jhi.germinate.server.database.codegen.tables.Experiments.EXPERIMENTS;
import static jhi.germinate.server.database.codegen.tables.Usergroupmembers.USERGROUPMEMBERS;

/**
 * COUSIN: the upload templates (migration V4.26.12.18.100), for data curators and administrators.
 * <ul>
 * <li>Seen: public ones by every data curator; private ones by their creator, the administrators and the users and user
 * groups given a permission (templatepermissions; the group Registered Users: everybody).</li>
 * <li>Changed or deleted: by their creator and the administrators.</li>
 * <li>A trials template has only traits, a climate one only climates; the type never changes. The items in the order
 * given (position). The observation date of a trait (a date trait whose short name is that of a trait that is not a
 * date followed by _OD) only with its trait; the page adds it after the trait, the user may move or remove it.</li>
 * <li>A trait without an observation date in the database gets one in the template only (V4.26.12.18.300: a row with
 * dateof_phenotype_id; item id null + observationDateOf + virtual): "<name> Observation Date", "<short name>_OD", date,
 * in the Excel like any other; the date trait is created when the Excel is imported. Once the database has the real
 * one, it is shown in its place.</li>
 * <li>A trials template has its germplasm list (V4.26.12.21.100): all germplasm (no ids kept), or the germplasm marked,
 * of a germplasm group or of a trials or pedigree dataset as they were when the list was saved (their ids kept, the
 * group or dataset and its name with them). Offered: the groups seen with members, the datasets the user can add to
 * (CousinDatasetUpload.appendable) with germplasm.</li>
 * </ul>
 * Refused: 400 { error: GERMPLASM_REQUIRED | GERMPLASM_SOURCE_INVALID | GERMPLASM_GROUP_NOT_FOUND | GERMPLASM_DATASET_NOT_FOUND | NAME_REQUIRED | NAME_TOO_LONG | TYPE_INVALID | TYPE_CHANGE | STATE_INVALID | ITEM_NOT_FOUND |
 * ITEMS_REQUIRED | ITEM_DUPLICATE | ITEM_NAME_DUPLICATE | OBSERVATION_DATE_ALONE | OBSERVATION_DATE_INVALID |
 * OBSERVATION_DATE_EXISTS | LOCATIONS_REQUIRED (climate) | LOCATION_NOT_FOUND | LOCATION_NAME_REQUIRED | LOCATION_NAME_TOO_LONG |
 * LOCATION_DUPLICATE | COUNTRY_NOT_FOUND | COORDINATES_INVALID | GROUP_NOT_FOUND, id }, 404, 409 { error: NOT_CREATOR |
 * NAME_EXISTS } (the name of a template never repeated, any case, whoever sees it)
 * (not 403: the page logs the user out on it). The jOOQ classes of the codegen jar don't know the tables, hence plain names.
 */
public class CousinTemplates
{
	public static final String TRIALS  = "trials";
	public static final String CLIMATE = "climate";

	private static final Map<String, Integer> TYPES  = Map.of(TRIALS, 3, CLIMATE, 5);
	private static final Map<String, Integer> STATES = Map.of(CousinFileresources.PUBLIC, 1, CousinFileresources.PRIVATE, 2);
	private static final int                  NAME_MAX = 255;

	public static final Table<Record>   TEMPLATES     = DSL.table(DSL.name("templates"));
	public static final Field<Integer>  T_ID          = DSL.field(DSL.name("templates", "id"), Integer.class);
	public static final Field<Integer>  T_TYPE        = DSL.field(DSL.name("templates", "datasettype_id"), Integer.class);
	public static final Field<String>   T_NAME        = DSL.field(DSL.name("templates", "name"), String.class);
	public static final Field<String>   T_DESCRIPTION = DSL.field(DSL.name("templates", "description"), String.class);
	public static final Field<Integer>  T_STATE       = DSL.field(DSL.name("templates", "templatestate_id"), Integer.class);
	public static final Field<Boolean>  T_ROW         = DSL.field(DSL.name("templates", "has_row"), Boolean.class);
	public static final Field<Boolean>  T_COLUMN      = DSL.field(DSL.name("templates", "has_column"), Boolean.class);
	public static final Field<Boolean>  T_BLOCK       = DSL.field(DSL.name("templates", "has_block"), Boolean.class);
	public static final Field<Boolean>  T_LATITUDE    = DSL.field(DSL.name("templates", "has_latitude"), Boolean.class);
	public static final Field<Boolean>  T_LONGITUDE   = DSL.field(DSL.name("templates", "has_longitude"), Boolean.class);
	public static final Field<Boolean>  T_ELEVATION   = DSL.field(DSL.name("templates", "has_elevation"), Boolean.class);
	// The germplasm list (V4.26.12.21.100): where it came from
	public static final Field<String>   T_G_SOURCE      = DSL.field(DSL.name("templates", "germplasm_source"), String.class);
	public static final Field<Integer>  T_G_SOURCE_ID   = DSL.field(DSL.name("templates", "germplasm_source_id"), Integer.class);
	public static final Field<String>   T_G_SOURCE_NAME = DSL.field(DSL.name("templates", "germplasm_source_name"), String.class);
	public static final Field<Integer>  T_CREATED_BY  = DSL.field(DSL.name("templates", "created_by"), Integer.class);
	public static final Field<Timestamp> T_CREATED_ON = DSL.field(DSL.name("templates", "created_on"), Timestamp.class);
	public static final Field<Timestamp> T_UPDATED_ON = DSL.field(DSL.name("templates", "updated_on"), Timestamp.class);

	public static final Table<Record>  ITEMS          = DSL.table(DSL.name("templateitems"));
	public static final Field<Integer> I_TEMPLATE     = DSL.field(DSL.name("templateitems", "template_id"), Integer.class);
	public static final Field<Integer> I_PHENOTYPE    = DSL.field(DSL.name("templateitems", "phenotype_id"), Integer.class);
	public static final Field<Integer> I_CLIMATE      = DSL.field(DSL.name("templateitems", "climate_id"), Integer.class);
	/** The trait whose observation date this is (one of this template only) */
	public static final Field<Integer> I_DATEOF       = DSL.field(DSL.name("templateitems", "dateof_phenotype_id"), Integer.class);
	private static final String DATE_NAME   = " Observation Date";
	private static final String DATE_SUFFIX = "_OD";
	public static final Field<Integer> I_POSITION     = DSL.field(DSL.name("templateitems", "position"), Integer.class);
	public static final Field<Boolean> I_REQUIRED     = DSL.field(DSL.name("templateitems", "required"), Boolean.class);

	public static final Table<Record>  LOCATIONS      = DSL.table(DSL.name("templatelocations"));
	public static final Field<Integer> L_TEMPLATE     = DSL.field(DSL.name("templatelocations", "template_id"), Integer.class);
	public static final Field<Integer> L_LOCATION     = DSL.field(DSL.name("templatelocations", "location_id"), Integer.class);
	// A location only named in the template (V4.26.12.18.200): imported with the Excel
	public static final Field<String>     L_SITE_NAME = DSL.field(DSL.name("templatelocations", "site_name"), String.class);
	public static final Field<Integer>    L_COUNTRY   = DSL.field(DSL.name("templatelocations", "country_id"), Integer.class);
	public static final Field<BigDecimal> L_LATITUDE  = DSL.field(DSL.name("templatelocations", "latitude"), BigDecimal.class);
	public static final Field<BigDecimal> L_LONGITUDE = DSL.field(DSL.name("templatelocations", "longitude"), BigDecimal.class);
	public static final Field<BigDecimal> L_ELEVATION = DSL.field(DSL.name("templatelocations", "elevation"), BigDecimal.class);
	public static final Field<Integer>    L_POSITION  = DSL.field(DSL.name("templatelocations", "position"), Integer.class);
	private static final int LOCATION_NAME_MAX = 255;

	public static final Table<Record>  GERMPLASM      = DSL.table(DSL.name("templategermplasm"));
	public static final Field<Integer> G_TEMPLATE     = DSL.field(DSL.name("templategermplasm", "template_id"), Integer.class);
	public static final Field<Integer> G_GERMPLASM    = DSL.field(DSL.name("templategermplasm", "germinatebase_id"), Integer.class);
	public static final String         SOURCE_ALL     = "all";
	private static final List<String>  GERMPLASM_SOURCES = List.of(SOURCE_ALL, "marked", "group", "dataset");
	private static final int           GERMPLASM_GROUP_TYPE = 3;
	private static final int           PEDIGREE_TYPE  = 7;
	private static final int           GENOTYPE_TYPE  = 1;

	public static final Table<Record>  PERMISSIONS    = DSL.table(DSL.name("templatepermissions"));
	public static final Field<Integer> P_TEMPLATE     = DSL.field(DSL.name("templatepermissions", "template_id"), Integer.class);
	public static final Field<Integer> P_USER         = DSL.field(DSL.name("templatepermissions", "user_id"), Integer.class);
	public static final Field<Integer> P_GROUP        = DSL.field(DSL.name("templatepermissions", "group_id"), Integer.class);

	/** What is sent to create or change a template (all of it each time) */
	public static class TemplateContent
	{
		public String     datasetType;
		public String     name;
		public String     description;
		public String     state;
		public Boolean    hasRow;
		public Boolean    hasColumn;
		public Boolean    hasBlock;
		public Boolean    hasLatitude;
		public Boolean    hasLongitude;
		public Boolean    hasElevation;
		/** In the order of their columns */
		public List<Item> items;
		/** Before V4.26.12.18.200: existing locations only (used when locations is null) */
		public List<Integer> locationIds;
		/** In their order: an existing location (locationId) or one named here */
		public List<LocationEntry> locations;
		public List<Integer> userIds;
		public List<Integer> groupIds;
		/** Trials: the germplasm list (required) */
		public GermplasmList germplasm;
	}

	/** A germplasm list: its source (all, marked, group, dataset), the group or dataset and its name, the germplasm (not for all) */
	public static class GermplasmList
	{
		public String        source;
		public Integer       sourceId;
		public String        sourceName;
		public List<Integer> ids;
	}

	public static class LocationEntry
	{
		/** An existing location; null: one named here with what follows */
		public Integer    locationId;
		public String     name;
		public Integer    countryId;
		public BigDecimal latitude;
		public BigDecimal longitude;
		public BigDecimal elevation;
	}

	public static class Item
	{
		/** The id of the trait or climate; null: the observation date of a trait in this template only */
		public Integer id;
		/** With id null: the trait whose observation date it is */
		public Integer observationDateOf;
		public Boolean required;
	}

	/** Refused: the status and { error: code, ... }; the transaction is undone */
	private static class RefusedException extends RuntimeException
	{
		private final Response.Status     status;
		private final Map<String, Object> content;

		private RefusedException(Response.Status status, Map<String, Object> content)
		{
			super(String.valueOf(content));
			this.status = status;
			this.content = content;
		}
	}

	private static RefusedException invalid(String code)
	{
		return new RefusedException(Response.Status.BAD_REQUEST, Map.of("error", code));
	}

	private static RefusedException invalid(String code, Integer id)
	{
		return new RefusedException(Response.Status.BAD_REQUEST, Map.of("error", code, "id", id));
	}

	private static Response answer(DSLContext context, java.util.function.Function<DSLContext, Object> action)
	{
		try
		{
			return Response.ok(context.transactionResult(configuration -> action.apply(DSL.using(configuration)))).build();
		}
		catch (RefusedException e)
		{
			Response.ResponseBuilder result = Response.status(e.status);
			return (e.content == null ? result : result.entity(e.content)).build();
		}
	}

	/** The templates this user sees: all for administrators */
	public static Condition visible(AuthenticationFilter.UserDetails user)
	{
		if (user != null && user.isAtLeast(UserType.ADMIN))
			return DSL.trueCondition();

		Condition result = T_STATE.eq(STATES.get(CousinFileresources.PUBLIC));
		Integer userId = user == null ? null : user.getId();
		if (userId != null && userId != -1000)
		{
			Condition permitted = DSL.exists(DSL.selectOne()
												.from(PERMISSIONS)
												.leftJoin(USERGROUPMEMBERS).on(USERGROUPMEMBERS.USERGROUP_ID.eq(P_GROUP))
												.where(P_TEMPLATE.eq(T_ID))
												.and(P_USER.eq(userId).or(USERGROUPMEMBERS.USER_ID.eq(userId))
													 .or(CousinRegisteredUsers.grants(P_GROUP, user))));
			result = result.or(T_CREATED_BY.eq(userId)).or(permitted);
		}
		return result;
	}

	/** The templates seen, the newest change first; datasetType: only those of this type (null: all) */
	public static List<Map<String, Object>> list(DSLContext context, AuthenticationFilter.UserDetails user, String datasetType)
	{
		Condition condition = visible(user);
		if (!StringUtils.isEmpty(datasetType))
		{
			Integer type = TYPES.get(datasetType);
			if (type == null)
				return new ArrayList<>();
			condition = condition.and(T_TYPE.eq(type));
		}
		Field<Integer> itemCount = DSL.field(DSL.selectCount().from(ITEMS).where(I_TEMPLATE.eq(T_ID))).as("item_count");
		Field<Integer> locationCount = DSL.field(DSL.selectCount().from(LOCATIONS).where(L_TEMPLATE.eq(T_ID))).as("location_count");

		List<Map<String, Object>> result = new ArrayList<>();
		for (Record r : context.select(T_ID, T_TYPE, T_NAME, T_DESCRIPTION, T_STATE, T_CREATED_BY, T_CREATED_ON, T_UPDATED_ON, itemCount, locationCount)
							   .from(TEMPLATES)
							   .where(condition)
							   .orderBy(T_UPDATED_ON.desc(), T_ID.desc()))
		{
			Map<String, Object> t = head(r, user);
			t.put("itemCount", r.get(itemCount));
			t.put("locationCount", r.get(locationCount));
			result.add(t);
		}
		return result;
	}

	private static Map<String, Object> head(Record r, AuthenticationFilter.UserDetails user)
	{
		Map<String, Object> t = new LinkedHashMap<>();
		t.put("templateId", r.get(T_ID));
		t.put("datasetType", typeName(r.get(T_TYPE)));
		t.put("name", r.get(T_NAME));
		t.put("description", r.get(T_DESCRIPTION));
		t.put("state", stateName(r.get(T_STATE)));
		t.put("createdBy", r.get(T_CREATED_BY));
		t.put("createdOn", r.get(T_CREATED_ON));
		t.put("updatedOn", r.get(T_UPDATED_ON));
		t.put("canEdit", CousinFileresources.canEdit(user, r.get(T_CREATED_BY)));
		return t;
	}

	/** A template seen by this user with its items, locations and (for who can change it) permissions */
	public static Response get(DSLContext context, AuthenticationFilter.UserDetails user, Integer id)
	{
		return answer(context, tx -> read(tx, user, id));
	}

	/** The template as get gives it; refused (404) when this user does not see it */
	public static Map<String, Object> read(DSLContext tx, AuthenticationFilter.UserDetails user, Integer id)
	{
		Record r = tx.select().from(TEMPLATES).where(T_ID.eq(id)).and(visible(user)).fetchOne();
		if (r == null)
			throw new RefusedException(Response.Status.NOT_FOUND, null);

		Map<String, Object> t = head(r, user);
		t.put("hasRow", r.get(T_ROW));
		t.put("hasColumn", r.get(T_COLUMN));
		t.put("hasBlock", r.get(T_BLOCK));
		t.put("hasLatitude", r.get(T_LATITUDE));
		t.put("hasLongitude", r.get(T_LONGITUDE));
		t.put("hasElevation", r.get(T_ELEVATION));
		t.put("items", items(tx, id, TRIALS.equals(t.get("datasetType"))));
		t.put("locations", locations(tx, id));
		if (Boolean.TRUE.equals(t.get("canEdit")))
		{
			t.put("userIds", tx.select(P_USER).from(PERMISSIONS).where(P_TEMPLATE.eq(id)).and(P_USER.isNotNull()).orderBy(P_USER).fetchInto(Integer.class));
			t.put("groupIds", tx.select(P_GROUP).from(PERMISSIONS).where(P_TEMPLATE.eq(id)).and(P_GROUP.isNotNull()).orderBy(P_GROUP).fetchInto(Integer.class));
		}
		// Trials: the germplasm list (none: a template saved before the lists)
		String source = r.get(T_G_SOURCE);
		if (TRIALS.equals(t.get("datasetType")) && source != null)
		{
			Map<String, Object> g = new LinkedHashMap<>();
			g.put("source", source);
			g.put("sourceId", r.get(T_G_SOURCE_ID));
			g.put("sourceName", r.get(T_G_SOURCE_NAME));
			if (SOURCE_ALL.equals(source))
			{
				g.put("count", tx.fetchCount(DSL.table(DSL.name("germinatebase"))));
			}
			else
			{
				List<Integer> ids = tx.select(G_GERMPLASM).from(GERMPLASM).where(G_TEMPLATE.eq(id)).orderBy(G_GERMPLASM).fetchInto(Integer.class);
				g.put("ids", ids);
				g.put("count", ids.size());
			}
			t.put("germplasm", g);
		}
		return t;
	}

	/** The items in the order of their columns, with what the Excel needs of their traits or climates */
	public static List<Map<String, Object>> items(DSLContext tx, Integer templateId, boolean trials)
	{
		String table = trials ? "phenotypes" : "climates";
		Field<Integer> itemId = trials ? I_PHENOTYPE : I_CLIMATE;
		Field<Integer> id = DSL.field(DSL.name("v", "id"), Integer.class);
		Field<Integer> unitId = DSL.field(DSL.name("v", "unit_id"), Integer.class);
		Field<Integer> uId = DSL.field(DSL.name("u", "id"), Integer.class);
		Field<String> shortName = DSL.field(DSL.name("v", "short_name"), String.class);

		List<Map<String, Object>> result = new ArrayList<>();
		for (Record r : tx.select(I_POSITION, I_REQUIRED, id, DSL.field(DSL.name("v", "name"), String.class).as("name"), shortName.as("short_name"),
									DSL.field(DSL.name("v", "description"), String.class).as("description"), DSL.field(DSL.name("v", "datatype"), String.class).as("datatype"),
									DSL.field(DSL.name("v", "restrictions"), String.class).as("restrictions"), unitId.as("unit_id"),
									DSL.field(DSL.name("u", "unit_name"), String.class).as("unit_name"), DSL.field(DSL.name("u", "unit_abbreviation"), String.class).as("unit_abbreviation"),
									DSL.field(DSL.name("u", "unit_description"), String.class).as("unit_description"),
									trials ? DSL.field(DSL.name("v", "setsize"), Integer.class).as("setsize") : DSL.inline((Integer) null).as("setsize"),
									trials ? DSL.field(DSL.name("v", "is_timeseries"), Boolean.class).as("is_timeseries") : DSL.inline((Boolean) null).as("is_timeseries"))
							.from(ITEMS)
							.join(DSL.table(DSL.name(table)).as("v")).on(id.eq(itemId))
							.leftJoin(DSL.table(DSL.name("units")).as("u")).on(uId.eq(unitId))
							.where(I_TEMPLATE.eq(templateId))
							.orderBy(I_POSITION, id))
		{
			Map<String, Object> item = new LinkedHashMap<>();
			item.put("position", r.get(I_POSITION));
			item.put("required", r.get(I_REQUIRED));
			item.put("id", r.get(id));
			item.put("name", r.get("name", String.class));
			item.put("shortName", r.get("short_name", String.class));
			item.put("description", r.get("description", String.class));
			item.put("datatype", r.get("datatype", String.class));
			String restrictions = r.get("restrictions", String.class);
			// As plain maps and lists: the answers are written by Jackson
			item.put("restrictions", StringUtils.isEmpty(restrictions) ? null : new Gson().fromJson(restrictions, Map.class));
			item.put("unitId", r.get("unit_id", Integer.class));
			item.put("unitName", r.get("unit_name", String.class));
			item.put("unitAbbreviation", r.get("unit_abbreviation", String.class));
			item.put("unitDescription", r.get("unit_description", String.class));
			if (trials)
			{
				item.put("setSize", r.get("setsize", Integer.class));
				item.put("isTimeseries", r.get("is_timeseries", Boolean.class));
				item.put("observationDateOf", observationDateOf(tx, r.get(id)));
			}
			result.add(item);
		}
		if (trials)
		{
			Field<Integer> oId = DSL.field(DSL.name("o", "id"), Integer.class);
			Field<String> oName = DSL.field(DSL.name("o", "name"), String.class);
			Field<String> oShort = DSL.field(DSL.name("o", "short_name"), String.class);
			Set<Object> there = new HashSet<>();
			result.forEach(i -> there.add(i.get("id")));
			for (Record r : tx.select(I_POSITION, I_REQUIRED, oId, oName, oShort)
							  .from(ITEMS)
							  .join(DSL.table(DSL.name("phenotypes")).as("o")).on(oId.eq(I_DATEOF))
							  .where(I_TEMPLATE.eq(templateId)))
			{
				Record real = realDate(tx, r.get(oShort));
				if (real != null && there.contains(real.get(DSL.field(DSL.name("id"), Integer.class))))
					continue;
				Map<String, Object> item = new LinkedHashMap<>();
				item.put("position", r.get(I_POSITION));
				item.put("required", r.get(I_REQUIRED));
				item.put("id", real == null ? null : real.get(DSL.field(DSL.name("id"), Integer.class)));
				item.put("name", real == null ? r.get(oName) + DATE_NAME : real.get(DSL.field(DSL.name("name"), String.class)));
				item.put("shortName", real == null ? r.get(oShort) + DATE_SUFFIX : real.get(DSL.field(DSL.name("short_name"), String.class)));
				item.put("description", real == null ? null : real.get(DSL.field(DSL.name("description"), String.class)));
				item.put("datatype", "date");
				item.put("restrictions", null);
				item.put("unitId", null);
				item.put("unitName", null);
				item.put("unitAbbreviation", null);
				item.put("unitDescription", null);
				item.put("setSize", null);
				item.put("isTimeseries", false);
				item.put("observationDateOf", r.get(oId));
				item.put("virtual", real == null);
				result.add(item);
			}
			result.sort(java.util.Comparator.comparing(i -> (Integer) i.get("position")));
		}
		return result;
	}

	/** The observation date the database has for a trait of this short name (the first one); null: none */
	private static Record realDate(DSLContext tx, String traitShortName)
	{
		if (traitShortName == null)
			return null;
		Field<Integer> dId = DSL.field(DSL.name("id"), Integer.class);
		return tx.select(dId, DSL.field(DSL.name("name"), String.class), DSL.field(DSL.name("short_name"), String.class), DSL.field(DSL.name("description"), String.class))
				 .from(DSL.table(DSL.name("phenotypes")))
				 .where(DSL.field(DSL.name("datatype"), String.class).eq("date"))
				 .and(DSL.field(DSL.name("short_name"), String.class).eq(traitShortName + DATE_SUFFIX))
				 .orderBy(dId)
				 .limit(1)
				 .fetchOne();
	}

	/** The locations of the LOCATION sheet in their order: an existing one with its values, or one named in the template */
	public static List<Map<String, Object>> locations(DSLContext tx, Integer templateId)
	{
		Table<Record> l = DSL.table(DSL.name("locations")).as("l");
		Table<Record> c = DSL.table(DSL.name("countries")).as("c");
		Field<Integer> lId = DSL.field(DSL.name("l", "id"), Integer.class);
		Field<Integer> countryId = DSL.coalesce(DSL.field(DSL.name("l", "country_id"), Integer.class), L_COUNTRY);
		Field<String> name = DSL.coalesce(DSL.field(DSL.name("l", "site_name"), String.class), L_SITE_NAME).as("name");
		Field<String> shortName = DSL.field(DSL.name("l", "site_name_short"), String.class).as("short_name");
		Field<BigDecimal> latitude = DSL.coalesce(DSL.field(DSL.name("l", "latitude"), BigDecimal.class), L_LATITUDE).as("latitude");
		Field<BigDecimal> longitude = DSL.coalesce(DSL.field(DSL.name("l", "longitude"), BigDecimal.class), L_LONGITUDE).as("longitude");
		Field<BigDecimal> elevation = DSL.coalesce(DSL.field(DSL.name("l", "elevation"), BigDecimal.class), L_ELEVATION).as("elevation");
		Field<Integer> country = countryId.as("country_id");
		List<Map<String, Object>> result = new ArrayList<>();
		for (Record r : tx.select(L_LOCATION, name, shortName, country, DSL.field(DSL.name("c", "country_code2"), String.class).as("country_code2"),
									DSL.field(DSL.name("c", "country_name"), String.class).as("country_name"), latitude, longitude, elevation)
							.from(LOCATIONS)
							.leftJoin(l).on(lId.eq(L_LOCATION))
							.leftJoin(c).on(DSL.field(DSL.name("c", "id"), Integer.class).eq(countryId))
							.where(L_TEMPLATE.eq(templateId))
							.orderBy(L_POSITION, DSL.field(DSL.name("templatelocations", "id"))))
		{
			Map<String, Object> m = new LinkedHashMap<>();
			m.put("locationId", r.get(L_LOCATION));
			m.put("locationName", r.get("name", String.class));
			m.put("locationNameShort", r.get("short_name", String.class));
			m.put("countryId", r.get("country_id", Integer.class));
			m.put("countryCode", r.get("country_code2", String.class));
			m.put("countryName", r.get("country_name", String.class));
			m.put("latitude", r.get("latitude", BigDecimal.class));
			m.put("longitude", r.get("longitude", BigDecimal.class));
			m.put("elevation", r.get("elevation", BigDecimal.class));
			result.add(m);
		}
		return result;
	}

	/** The locations of the trials and climate datasets this user sees (offered for a template), by name */
	public static List<Map<String, Object>> datasetLocations(DSLContext context, List<Integer> datasetIds)
	{
		if (datasetIds.isEmpty())
			return new ArrayList<>();
		Field<Integer> locationId = DSL.field(DSL.name("location_id"), Integer.class);
		Field<Integer> datasetId = DSL.field(DSL.name("dataset_id"), Integer.class);
		Select<Record1<Integer>> used = DSL.select(locationId).from(DSL.table(DSL.name("datasetlocations"))).where(datasetId.in(datasetIds))
										   .union(DSL.select(locationId).from(DSL.table(DSL.name("trialsetup"))).where(datasetId.in(datasetIds)).and(locationId.isNotNull()))
										   .union(DSL.select(locationId).from(DSL.table(DSL.name("climatedata"))).where(datasetId.in(datasetIds)).and(locationId.isNotNull()));
		Field<Integer> id = DSL.field(DSL.name("l", "id"), Integer.class);
		Field<Integer> countryId = DSL.field(DSL.name("l", "country_id"), Integer.class);
		Field<String> siteName = DSL.field(DSL.name("l", "site_name"), String.class);
		List<Map<String, Object>> result = new ArrayList<>();
		for (Record r : context.select(id, siteName.as("site_name"), DSL.field(DSL.name("l", "site_name_short"), String.class).as("site_name_short"), countryId.as("country_id"),
										 DSL.field(DSL.name("c", "country_code2"), String.class).as("country_code2"), DSL.field(DSL.name("c", "country_name"), String.class).as("country_name"),
										 DSL.field(DSL.name("l", "latitude"), BigDecimal.class).as("latitude"), DSL.field(DSL.name("l", "longitude"), BigDecimal.class).as("longitude"),
										 DSL.field(DSL.name("l", "elevation"), BigDecimal.class).as("elevation"))
							   .from(DSL.table(DSL.name("locations")).as("l"))
							   .leftJoin(DSL.table(DSL.name("countries")).as("c")).on(DSL.field(DSL.name("c", "id"), Integer.class).eq(countryId))
							   .where(id.in(used))
							   .orderBy(siteName, id))
		{
			Map<String, Object> m = new LinkedHashMap<>();
			m.put("locationId", r.get(id));
			m.put("locationName", r.get("site_name", String.class));
			m.put("locationNameShort", r.get("site_name_short", String.class));
			m.put("countryId", r.get("country_id", Integer.class));
			m.put("countryCode", r.get("country_code2", String.class));
			m.put("countryName", r.get("country_name", String.class));
			m.put("latitude", r.get("latitude", BigDecimal.class));
			m.put("longitude", r.get("longitude", BigDecimal.class));
			m.put("elevation", r.get("elevation", BigDecimal.class));
			result.add(m);
		}
		return result;
	}

	/**
	 * The traits (trials) or climates to add to a template, a page at a time, by name: { total, data }. Not the
	 * observation dates (they come with their trait: observationDate on the trait). search: in the name, short name
	 * and unit, any case. datatype: only those of that data type. id: only that one (a trait just created).
	 */
	public static Response variables(DSLContext context, String datasetType, String search, String datatype, Integer page, Integer limit, Integer id)
	{
		return answer(context, tx -> variablePage(tx, datasetType, search, datatype, page, limit, id));
	}

	private static Map<String, Object> variablePage(DSLContext context, String datasetType, String search, String datatype, Integer page, Integer limit, Integer id)
	{
		if (!TYPES.containsKey(datasetType))
			throw invalid("TYPE_INVALID");
		boolean trials = TRIALS.equals(datasetType);
		String table = trials ? "phenotypes" : "climates";
		Field<Integer> vId = DSL.field(DSL.name("v", "id"), Integer.class);
		Field<String> vName = DSL.field(DSL.name("v", "name"), String.class);
		Field<String> vShort = DSL.field(DSL.name("v", "short_name"), String.class);
		Field<String> vType = DSL.field(DSL.name("v", "datatype"), String.class);
		Field<Integer> vUnit = DSL.field(DSL.name("v", "unit_id"), Integer.class);
		Field<String> uName = DSL.field(DSL.name("u", "unit_name"), String.class);
		Field<String> uAbbreviation = DSL.field(DSL.name("u", "unit_abbreviation"), String.class);

		Condition condition = DSL.noCondition();
		if (trials)
		{
			Field<String> oShort = DSL.field(DSL.name("o", "short_name"), String.class);
			condition = condition.andNot(vType.eq("date").andExists(DSL.selectOne().from(DSL.table(DSL.name("phenotypes")).as("o"))
																	   .where(DSL.field(DSL.name("o", "datatype"), String.class).ne("date"))
																	   .and(DSL.concat(oShort, DSL.val("_OD")).eq(vShort))));
		}
		if (id != null)
			condition = condition.and(vId.eq(id));
		if (trim(datatype) != null)
			condition = condition.and(vType.eq(trim(datatype)));
		String query = trim(search);
		if (query != null)
			condition = condition.and(vName.containsIgnoreCase(query).or(vShort.containsIgnoreCase(query)).or(uName.containsIgnoreCase(query)).or(uAbbreviation.containsIgnoreCase(query)));

		Table<?> from = DSL.table(DSL.name(table)).as("v").leftJoin(DSL.table(DSL.name("units")).as("u")).on(DSL.field(DSL.name("u", "id"), Integer.class).eq(vUnit));
		int size = limit == null || limit < 1 ? 40 : Math.min(limit, 200);
		int offset = (page == null || page < 1 ? 0 : page - 1) * size;

		Map<String, Object> result = new LinkedHashMap<>();
		result.put("total", context.selectCount().from(from).where(condition).fetchOne(0, Integer.class));
		List<Map<String, Object>> data = new ArrayList<>();
		for (Record r : context.select(vId, vName, vShort, vType, DSL.field(DSL.name("v", "restrictions"), String.class).as("restrictions"), uName, uAbbreviation)
							   .from(from).where(condition).orderBy(vName, vId).limit(size).offset(offset))
			data.add(variable(r.get(vId), r.get(vName), r.get(vShort), r.get(vType), r.get("restrictions", String.class), r.get(uName), r.get(uAbbreviation)));

		// The observation date of each trait (the first one with its short name + _OD)
		if (trials)
		{
			Set<String> dateNames = new HashSet<>();
			data.stream().filter(v -> !"date".equals(v.get("datatype")) && v.get("shortName") != null).forEach(v -> dateNames.add(v.get("shortName") + "_OD"));
			Map<String, Map<String, Object>> dates = new HashMap<>();
			if (!dateNames.isEmpty())
				for (Record r : context.select(vId, vName, vShort, vType, DSL.field(DSL.name("v", "restrictions"), String.class).as("restrictions"), uName, uAbbreviation)
									   .from(from).where(vType.eq("date")).and(vShort.in(dateNames)).orderBy(vId))
					dates.putIfAbsent(r.get(vShort), variable(r.get(vId), r.get(vName), r.get(vShort), r.get(vType), r.get("restrictions", String.class), r.get(uName), r.get(uAbbreviation)));
			data.forEach(v -> v.put("observationDate", "date".equals(v.get("datatype")) ? null : dates.get(v.get("shortName") + "_OD")));
		}
		result.put("data", data);
		return result;
	}

	private static Map<String, Object> variable(Integer id, String name, String shortName, String datatype, String restrictions, String unitName, String unitAbbreviation)
	{
		Map<String, Object> v = new LinkedHashMap<>();
		v.put("id", id);
		v.put("name", name);
		v.put("shortName", shortName);
		v.put("datatype", datatype);
		// As plain maps and lists: the answers are written by Jackson
		v.put("restrictions", StringUtils.isEmpty(restrictions) ? null : new Gson().fromJson(restrictions, Map.class));
		v.put("unitName", unitName);
		v.put("unitAbbreviation", unitAbbreviation);
		return v;
	}


	/** The id of the trait a date trait is the observation date of; null when it isn't one */
	private static Integer observationDateOf(DSLContext tx, Integer traitId)
	{
		Field<Integer> id = DSL.field(DSL.name("p", "id"), Integer.class);
		Field<Integer> dateId = DSL.field(DSL.name("d", "id"), Integer.class);
		return tx.select(id)
				 .from(DSL.table(DSL.name("phenotypes")).as("d"))
				 .join(DSL.table(DSL.name("phenotypes")).as("p"))
				 .on(DSL.field(DSL.name("d", "short_name"), String.class).eq(DSL.concat(DSL.field(DSL.name("p", "short_name"), String.class), DSL.val("_OD"))))
				 .and(DSL.field(DSL.name("p", "datatype"), String.class).ne("date"))
				 .where(dateId.eq(traitId))
				 .and(DSL.field(DSL.name("d", "datatype"), String.class).eq("date"))
				 .orderBy(id)
				 .limit(1)
				 .fetchOne(id);
	}

	public static Response create(DSLContext context, AuthenticationFilter.UserDetails user, TemplateContent content)
	{
		return answer(context, tx -> {
			int type = type(content);
			Map<Field<?>, Object> values = values(content, type);
			nameFree(tx, (String) values.get(T_NAME), null);
			values.put(T_TYPE, type);
			Integer createdBy = user == null || user.getId() == null || user.getId() < 0 ? null : user.getId();
			values.put(T_CREATED_BY, createdBy);
			tx.insertInto(TEMPLATES).set(values).execute();
			Integer id = tx.lastID().intValue();
			saveParts(tx, id, type, content);
			return read(tx, user, id);
		});
	}

	public static Response update(DSLContext context, AuthenticationFilter.UserDetails user, Integer id, TemplateContent content)
	{
		return answer(context, tx -> {
			Record current = editable(tx, user, id);
			int type = type(content);
			if (type != current.get(T_TYPE))
				throw invalid("TYPE_CHANGE");
			Map<Field<?>, Object> values = values(content, type);
			nameFree(tx, (String) values.get(T_NAME), id);
			tx.update(TEMPLATES).set(values).where(T_ID.eq(id)).execute();
			tx.deleteFrom(ITEMS).where(I_TEMPLATE.eq(id)).execute();
			tx.deleteFrom(LOCATIONS).where(L_TEMPLATE.eq(id)).execute();
			tx.deleteFrom(GERMPLASM).where(G_TEMPLATE.eq(id)).execute();
			tx.deleteFrom(PERMISSIONS).where(P_TEMPLATE.eq(id)).execute();
			saveParts(tx, id, type, content);
			return read(tx, user, id);
		});
	}

	/** With its items, locations and permissions (cascade) */
	public static Response delete(DSLContext context, AuthenticationFilter.UserDetails user, Integer id)
	{
		return answer(context, tx -> {
			editable(tx, user, id);
			tx.deleteFrom(TEMPLATES).where(T_ID.eq(id)).execute();
			return true;
		});
	}

	/** Seen and changeable by this user, locked until the end of the transaction */
	private static Record editable(DSLContext tx, AuthenticationFilter.UserDetails user, Integer id)
	{
		Record r = tx.select().from(TEMPLATES).where(T_ID.eq(id)).and(visible(user)).forUpdate().fetchOne();
		if (r == null)
			throw new RefusedException(Response.Status.NOT_FOUND, null);
		if (!CousinFileresources.canEdit(user, r.get(T_CREATED_BY)))
			throw new RefusedException(Response.Status.CONFLICT, Map.of("error", "NOT_CREATOR"));
		return r;
	}

	/** No other template (but the one changed) with this name, any case: refused 409 NAME_EXISTS */
	private static void nameFree(DSLContext tx, String name, Integer exceptId)
	{
		Condition same = DSL.lower(T_NAME).eq(name.toLowerCase(Locale.ROOT));
		if (exceptId != null)
			same = same.and(T_ID.ne(exceptId));
		if (tx.fetchExists(TEMPLATES, same))
			throw new RefusedException(Response.Status.CONFLICT, Map.of("error", "NAME_EXISTS"));
	}

	private static int type(TemplateContent content)
	{
		Integer type = content == null || content.datasetType == null ? null : TYPES.get(content.datasetType);
		if (type == null)
			throw invalid("TYPE_INVALID");
		return type;
	}

	/** The columns of templates; updated_on set here, as the items, locations and permissions change with it */
	private static Map<Field<?>, Object> values(TemplateContent content, int type)
	{
		String name = trim(content.name);
		if (name == null)
			throw invalid("NAME_REQUIRED");
		if (name.length() > NAME_MAX)
			throw invalid("NAME_TOO_LONG");
		Integer state = content.state == null ? null : STATES.get(content.state);
		if (state == null)
			throw invalid("STATE_INVALID");

		boolean trials = type == TYPES.get(TRIALS);
		Map<Field<?>, Object> values = new LinkedHashMap<>();
		values.put(T_NAME, name);
		values.put(T_DESCRIPTION, trim(content.description));
		values.put(T_STATE, state);
		// Climates: no such columns, left as their default
		values.put(T_ROW, !trials || !Boolean.FALSE.equals(content.hasRow));
		values.put(T_COLUMN, !trials || !Boolean.FALSE.equals(content.hasColumn));
		values.put(T_BLOCK, !trials || !Boolean.FALSE.equals(content.hasBlock));
		values.put(T_LATITUDE, !trials || !Boolean.FALSE.equals(content.hasLatitude));
		values.put(T_LONGITUDE, !trials || !Boolean.FALSE.equals(content.hasLongitude));
		values.put(T_ELEVATION, !trials || !Boolean.FALSE.equals(content.hasElevation));
		values.put(T_UPDATED_ON, DSL.currentTimestamp());
		return values;
	}

	private static void saveParts(DSLContext tx, Integer id, int type, TemplateContent content)
	{
		boolean trials = type == TYPES.get(TRIALS);
		Table<Record> variables = DSL.table(DSL.name(trials ? "phenotypes" : "climates"));
		Field<Integer> variableId = DSL.field(DSL.name(trials ? "phenotypes" : "climates", "id"), Integer.class);
		Field<Integer> itemColumn = trials ? I_PHENOTYPE : I_CLIMATE;

		List<Item> items = content.items == null ? List.of() : content.items;
		// Never a template without a trait or climate
		if (items.isEmpty())
			throw invalid("ITEMS_REQUIRED");
		Set<Integer> ids = new LinkedHashSet<>();
		// The traits with an observation date of this template only
		Set<Integer> dateOwners = new LinkedHashSet<>();
		for (Item item : items)
		{
			if (item == null)
				throw invalid("ITEM_NOT_FOUND");
			if (item.id == null)
			{
				if (!trials || item.observationDateOf == null)
					throw invalid("ITEM_NOT_FOUND");
				if (!dateOwners.add(item.observationDateOf))
					throw invalid("ITEM_DUPLICATE", item.observationDateOf);
			}
			else if (!ids.add(item.id))
				throw invalid("ITEM_DUPLICATE", item.id);
		}
		// Of the kind of the template; never two with the same name (the DATA sheet headers are the names), any case
		Field<String> variableName = DSL.field(DSL.name(trials ? "phenotypes" : "climates", "name"), String.class);
		Field<String> variableShort = DSL.field(DSL.name(trials ? "phenotypes" : "climates", "short_name"), String.class);
		Field<String> variableType = DSL.field(DSL.name(trials ? "phenotypes" : "climates", "datatype"), String.class);
		Map<Integer, Record> found = new HashMap<>();
		tx.select(variableId, variableName, variableShort, variableType).from(variables).where(variableId.in(ids)).forEach(r -> found.put(r.get(variableId), r));
		Set<String> names = new HashSet<>();
		// A date of this template only: with its trait, a trait that is not a date, has a short name and no date in the database
		for (Integer owner : dateOwners)
		{
			Record trait = found.get(owner);
			if (trait == null)
				throw invalid("OBSERVATION_DATE_ALONE", owner);
			if ("date".equals(trait.get(variableType)) || trait.get(variableShort) == null)
				throw invalid("OBSERVATION_DATE_INVALID", owner);
			if (realDate(tx, trait.get(variableShort)) != null)
				throw invalid("OBSERVATION_DATE_EXISTS", owner);
			if (!names.add((trait.get(variableName) + DATE_NAME).trim().toLowerCase(Locale.ROOT)))
				throw invalid("ITEM_NAME_DUPLICATE", owner);
		}
		for (Integer itemId : ids)
		{
			if (!found.containsKey(itemId))
				throw invalid("ITEM_NOT_FOUND", itemId);
			String name = found.get(itemId).get(variableName);
			if (name != null && !names.add(name.trim().toLowerCase(Locale.ROOT)))
				throw invalid("ITEM_NAME_DUPLICATE", itemId);
			// An observation date never without its trait
			if (trials)
			{
				Integer trait = observationDateOf(tx, itemId);
				if (trait != null && !ids.contains(trait))
					throw invalid("OBSERVATION_DATE_ALONE", itemId);
			}
		}
		int position = 1;
		for (Item item : items)
			tx.insertInto(ITEMS)
			  .set(I_TEMPLATE, id)
			  .set(item.id == null ? I_DATEOF : itemColumn, item.id == null ? item.observationDateOf : item.id)
			  .set(I_POSITION, position++)
			  .set(I_REQUIRED, Boolean.TRUE.equals(item.required))
			  .execute();

		saveLocations(tx, id, content, trials);
		if (trials)
			saveGermplasm(tx, id, content.germplasm);

		Set<Integer> userIds = new LinkedHashSet<>(content.userIds == null ? List.of() : content.userIds);
		userIds.remove(null);
		for (Integer u : userIds)
			tx.insertInto(PERMISSIONS).set(P_TEMPLATE, id).set(P_USER, u).execute();

		Set<Integer> groupIds = new LinkedHashSet<>(content.groupIds == null ? List.of() : content.groupIds);
		groupIds.remove(null);
		Field<Integer> groupId = DSL.field(DSL.name("usergroups", "id"), Integer.class);
		Set<Integer> groups = new HashSet<>(tx.select(groupId).from(DSL.table(DSL.name("usergroups"))).where(groupId.in(groupIds)).fetchInto(Integer.class));
		for (Integer g : groupIds)
		{
			if (!groups.contains(g))
				throw invalid("GROUP_NOT_FOUND", g);
			tx.insertInto(PERMISSIONS).set(P_TEMPLATE, id).set(P_GROUP, g).execute();
		}
	}

	/** The locations in their order: existing ones (found), named ones (a name, a known country, right coordinates); no name twice */
	private static void saveLocations(DSLContext tx, Integer id, TemplateContent content, boolean trials)
	{
		List<LocationEntry> entries = new ArrayList<>();
		if (content.locations != null)
			content.locations.stream().filter(Objects::nonNull).forEach(entries::add);
		else if (content.locationIds != null)
			content.locationIds.stream().filter(Objects::nonNull).forEach(l -> { LocationEntry e = new LocationEntry(); e.locationId = l; entries.add(e); });
		// Climate: every DATA row needs a location of the LOCATION sheet, never a template without one
		if (!trials && entries.isEmpty())
			throw invalid("LOCATIONS_REQUIRED");

		Field<Integer> locationId = DSL.field(DSL.name("locations", "id"), Integer.class);
		Field<String> siteName = DSL.field(DSL.name("locations", "site_name"), String.class);
		Field<Integer> countryId = DSL.field(DSL.name("countries", "id"), Integer.class);
		Set<Integer> seenIds = new HashSet<>();
		Set<String> seenNames = new HashSet<>();
		int position = 1;
		for (LocationEntry e : entries)
		{
			String name;
			if (e.locationId != null)
			{
				name = tx.select(siteName).from(DSL.table(DSL.name("locations"))).where(locationId.eq(e.locationId)).fetchOne(siteName);
				if (name == null && !tx.fetchExists(DSL.table(DSL.name("locations")), locationId.eq(e.locationId)))
					throw invalid("LOCATION_NOT_FOUND", e.locationId);
				if (!seenIds.add(e.locationId))
					throw invalid("LOCATION_DUPLICATE", e.locationId);
			}
			else
			{
				name = trim(e.name);
				if (name == null)
					throw invalid("LOCATION_NAME_REQUIRED");
				if (name.length() > LOCATION_NAME_MAX)
					throw invalid("LOCATION_NAME_TOO_LONG");
				if (e.countryId != null && !tx.fetchExists(DSL.table(DSL.name("countries")), countryId.eq(e.countryId)))
					throw invalid("COUNTRY_NOT_FOUND", e.countryId);
				if ((e.latitude != null && e.latitude.abs().compareTo(BigDecimal.valueOf(90)) > 0) || (e.longitude != null && e.longitude.abs().compareTo(BigDecimal.valueOf(180)) > 0))
					throw invalid("COORDINATES_INVALID");
			}
			// The LOCATION sheet and the list of the Location column go by name
			if (name != null && !seenNames.add(name.toLowerCase(Locale.ROOT)))
				throw e.locationId == null ? invalid("LOCATION_DUPLICATE") : invalid("LOCATION_DUPLICATE", e.locationId);

			if (e.locationId != null)
				tx.insertInto(LOCATIONS).set(L_TEMPLATE, id).set(L_LOCATION, e.locationId).set(L_POSITION, position++).execute();
			else
				tx.insertInto(LOCATIONS).set(L_TEMPLATE, id).set(L_SITE_NAME, name).set(L_COUNTRY, e.countryId)
				  .set(L_LATITUDE, e.latitude).set(L_LONGITUDE, e.longitude).set(L_ELEVATION, e.elevation).set(L_POSITION, position++).execute();
		}
	}

	/** The germplasm list: required; all (no ids), or germplasm that exist (none: refused) */
	private static void saveGermplasm(DSLContext tx, Integer id, GermplasmList list)
	{
		if (list == null || list.source == null || !GERMPLASM_SOURCES.contains(list.source))
			throw invalid("GERMPLASM_REQUIRED");
		boolean all = SOURCE_ALL.equals(list.source);
		List<Integer> ids = all ? List.of() : existingGermplasm(tx, list.ids);
		if (!all && ids.isEmpty())
			throw invalid("GERMPLASM_REQUIRED");
		boolean withSource = "group".equals(list.source) || "dataset".equals(list.source);
		String name = trim(list.sourceName);
		tx.update(TEMPLATES)
		  .set(T_G_SOURCE, list.source)
		  .set(T_G_SOURCE_ID, withSource ? list.sourceId : null)
		  .set(T_G_SOURCE_NAME, !withSource || name == null ? null : name.substring(0, Math.min(name.length(), NAME_MAX)))
		  .where(T_ID.eq(id))
		  .execute();
		for (int from = 0; from < ids.size(); from += 1000)
		{
			InsertValuesStep2<Record, Integer, Integer> insert = tx.insertInto(GERMPLASM, G_TEMPLATE, G_GERMPLASM);
			for (Integer g : ids.subList(from, Math.min(from + 1000, ids.size())))
				insert = insert.values(id, g);
			insert.execute();
		}
	}

	/** Those of these germplasm ids that exist, in order */
	private static List<Integer> existingGermplasm(DSLContext tx, Collection<Integer> ids)
	{
		Set<Integer> wanted = new TreeSet<>();
		if (ids != null)
			ids.stream().filter(Objects::nonNull).forEach(wanted::add);
		if (wanted.isEmpty())
			return new ArrayList<>();
		Field<Integer> base = DSL.field(DSL.name("germinatebase", "id"), Integer.class);
		List<Integer> result = new ArrayList<>();
		List<Integer> all = new ArrayList<>(wanted);
		for (int from = 0; from < all.size(); from += 5000)
			result.addAll(tx.select(base).from(DSL.table(DSL.name("germinatebase"))).where(base.in(all.subList(from, Math.min(from + 5000, all.size())))).orderBy(base).fetchInto(Integer.class));
		return result;
	}

	/**
	 * The germplasm of a list (as read gives it, or as germplasmList answers): [name, display name] by name, every germplasm
	 * for all; null without a list (a template saved before the lists).
	 */
	@SuppressWarnings("unchecked")
	public static List<String[]> germplasmNames(DSLContext tx, Map<String, Object> germplasm)
	{
		if (germplasm == null)
			return null;
		Field<Integer> id = DSL.field(DSL.name("germinatebase", "id"), Integer.class);
		Field<String> name = DSL.field(DSL.name("germinatebase", "name"), String.class);
		Field<String> display = DSL.field(DSL.name("germinatebase", "display_name"), String.class);
		List<String[]> result = new ArrayList<>();
		List<Integer> ids = (List<Integer>) germplasm.get("ids");
		if (ids == null)
		{
			tx.select(name, display).from(DSL.table(DSL.name("germinatebase"))).where(name.isNotNull()).forEach(r -> result.add(new String[]{r.value1(), r.value2()}));
		}
		else
		{
			for (int from = 0; from < ids.size(); from += 5000)
				tx.select(name, display).from(DSL.table(DSL.name("germinatebase"))).where(id.in(ids.subList(from, Math.min(from + 5000, ids.size())))).and(name.isNotNull())
				  .forEach(r -> result.add(new String[]{r.value1(), r.value2()}));
		}
		result.sort((a, b) -> a[0].compareToIgnoreCase(b[0]));
		return result;
	}

	/** The germplasm groups this user sees: administrators all, the others the public ones and their own */
	private static Condition groupVisible(AuthenticationFilter.UserDetails user, Field<Boolean> visibility, Field<Integer> createdBy)
	{
		if (user != null && user.isAtLeast(UserType.ADMIN))
			return DSL.trueCondition();
		Condition result = visibility.eq(true);
		return user == null || user.getId() == null ? result : result.or(createdBy.eq(user.getId()));
	}

	/** The germplasm of a dataset: trials, those of its plots; pedigree, those of its pedigrees (with their parents) and definitions */
	private static Select<Record1<Integer>> datasetGermplasm(int type, int datasetId)
	{
		Field<Integer> dataset = DSL.field(DSL.name("dataset_id"), Integer.class);
		Field<Integer> germplasm = DSL.field(DSL.name("germinatebase_id"), Integer.class);
		if (type == PEDIGREE_TYPE)
			return DSL.select(germplasm).from(DSL.table(DSL.name("pedigrees"))).where(dataset.eq(datasetId))
					  .union(DSL.select(DSL.field(DSL.name("parent_id"), Integer.class)).from(DSL.table(DSL.name("pedigrees"))).where(dataset.eq(datasetId)))
					  .union(DSL.select(germplasm).from(DSL.table(DSL.name("pedigreedefinitions"))).where(dataset.eq(datasetId)));
		// Genotype: its germplasm members (datasetmembertype 2)
		if (type == GENOTYPE_TYPE)
			return DSL.selectDistinct(DSL.field(DSL.name("foreign_id"), Integer.class)).from(DSL.table(DSL.name("datasetmembers")))
					  .where(dataset.eq(datasetId)).and(DSL.field(DSL.name("datasetmembertype_id"), Integer.class).eq(2));
		return DSL.selectDistinct(germplasm).from(DSL.table(DSL.name("trialsetup"))).where(dataset.eq(datasetId));
	}

	/** The datasets a list may come from: the trials, pedigree and genotype ones this user can add to */
	private static Condition listDatasets(AuthenticationFilter.UserDetails user)
	{
		boolean admin = user != null && user.isAtLeast(UserType.ADMIN);
		Integer userId = user == null ? null : user.getId();
		return CousinDatasetUpload.appendable(3, userId, admin).or(CousinDatasetUpload.appendable(PEDIGREE_TYPE, userId, admin)).or(CousinDatasetUpload.appendable(GENOTYPE_TYPE, userId, admin));
	}

	/**
	 * Where a germplasm list may come from: { all (the number of germplasm), groups [{ id, name, count }] (those seen with
	 * members), datasets [{ id, name, description, experimentName, datasetType (trials, pedigree), count }] (those the
	 * user can add to with germplasm) }. The marked germplasm are the page's.
	 */
	public static Response germplasmSources(DSLContext context, AuthenticationFilter.UserDetails user)
	{
		return answer(context, tx -> {
			Map<String, Object> result = new LinkedHashMap<>();
			result.put(SOURCE_ALL, tx.fetchCount(DSL.table(DSL.name("germinatebase"))));

			Field<Integer> gId = DSL.field(DSL.name("g", "id"), Integer.class);
			Field<String> gName = DSL.field(DSL.name("g", "name"), String.class);
			Field<Integer> members = DSL.field(DSL.selectCount().from(DSL.table(DSL.name("groupmembers")).as("m")).where(DSL.field(DSL.name("m", "group_id"), Integer.class).eq(gId))).as("members");
			List<Map<String, Object>> groups = new ArrayList<>();
			for (Record r : tx.select(gId, gName, members)
							  .from(DSL.table(DSL.name("groups")).as("g"))
							  .where(DSL.field(DSL.name("g", "grouptype_id"), Integer.class).eq(GERMPLASM_GROUP_TYPE))
							  .and(groupVisible(user, DSL.field(DSL.name("g", "visibility"), Boolean.class), DSL.field(DSL.name("g", "created_by"), Integer.class)))
							  .orderBy(gName, gId))
			{
				Integer count = r.get(members);
				if (count == null || count == 0)
					continue;
				Map<String, Object> g = new LinkedHashMap<>();
				g.put("id", r.get(gId));
				g.put("name", r.get(gName));
				g.put("count", count);
				groups.add(g);
			}
			result.put("groups", groups);

			List<Map<String, Object>> datasets = new ArrayList<>();
			for (Record r : tx.select(DATASETS.ID, DATASETS.NAME, DATASETS.DESCRIPTION, DATASETS.DATASETTYPE_ID, EXPERIMENTS.EXPERIMENT_NAME)
							  .from(DATASETS)
							  .leftJoin(EXPERIMENTS).on(EXPERIMENTS.ID.eq(DATASETS.EXPERIMENT_ID))
							  .where(listDatasets(user))
							  .orderBy(DATASETS.NAME, DATASETS.ID))
			{
				int count = tx.fetchCount(datasetGermplasm(r.get(DATASETS.DATASETTYPE_ID), r.get(DATASETS.ID)));
				if (count == 0)
					continue;
				Map<String, Object> d = new LinkedHashMap<>();
				d.put("id", r.get(DATASETS.ID));
				d.put("name", r.get(DATASETS.NAME));
				d.put("description", r.get(DATASETS.DESCRIPTION));
				d.put("experimentName", r.get(EXPERIMENTS.EXPERIMENT_NAME));
				int type = r.get(DATASETS.DATASETTYPE_ID);
				d.put("datasetType", type == PEDIGREE_TYPE ? "pedigree" : type == GENOTYPE_TYPE ? "genotype" : TRIALS);
				d.put("count", count);
				datasets.add(d);
			}
			result.put("datasets", datasets);
			return result;
		});
	}

	/**
	 * A germplasm list as it is now (Save List, the preview): { source, sourceId, sourceName, ids (not for all), count }.
	 * marked: the ids given that exist; group, dataset: one this user sees (refused otherwise).
	 */
	public static Response germplasmList(DSLContext context, AuthenticationFilter.UserDetails user, GermplasmList list)
	{
		return answer(context, tx -> {
			if (list == null || list.source == null || !GERMPLASM_SOURCES.contains(list.source))
				throw invalid("GERMPLASM_SOURCE_INVALID");
			Map<String, Object> result = new LinkedHashMap<>();
			result.put("source", list.source);
			if (SOURCE_ALL.equals(list.source))
			{
				result.put("count", tx.fetchCount(DSL.table(DSL.name("germinatebase"))));
				return result;
			}
			List<Integer> ids;
			if ("group".equals(list.source))
			{
				Field<Integer> gId = DSL.field(DSL.name("g", "id"), Integer.class);
				Field<String> gName = DSL.field(DSL.name("g", "name"), String.class);
				Record g = list.sourceId == null ? null : tx.select(gId, gName)
															.from(DSL.table(DSL.name("groups")).as("g"))
															.where(gId.eq(list.sourceId))
															.and(DSL.field(DSL.name("g", "grouptype_id"), Integer.class).eq(GERMPLASM_GROUP_TYPE))
															.and(groupVisible(user, DSL.field(DSL.name("g", "visibility"), Boolean.class), DSL.field(DSL.name("g", "created_by"), Integer.class)))
															.fetchOne();
				if (g == null)
					throw invalid("GERMPLASM_GROUP_NOT_FOUND", list.sourceId);
				result.put("sourceId", g.get(gId));
				result.put("sourceName", g.get(gName));
				ids = existingGermplasm(tx, tx.select(DSL.field(DSL.name("foreign_id"), Integer.class)).from(DSL.table(DSL.name("groupmembers")))
											   .where(DSL.field(DSL.name("group_id"), Integer.class).eq(list.sourceId)).fetchInto(Integer.class));
			}
			else if ("dataset".equals(list.source))
			{
				Record d = list.sourceId == null ? null : tx.select(DATASETS.ID, DATASETS.NAME, DATASETS.DATASETTYPE_ID).from(DATASETS)
															.where(DATASETS.ID.eq(list.sourceId)).and(listDatasets(user)).fetchOne();
				if (d == null)
					throw invalid("GERMPLASM_DATASET_NOT_FOUND", list.sourceId);
				result.put("sourceId", d.get(DATASETS.ID));
				result.put("sourceName", d.get(DATASETS.NAME));
				ids = existingGermplasm(tx, tx.fetch(datasetGermplasm(d.get(DATASETS.DATASETTYPE_ID), d.get(DATASETS.ID))).getValues(0, Integer.class));
			}
			else
			{
				ids = existingGermplasm(tx, list.ids);
			}
			if (ids.isEmpty())
				throw invalid("GERMPLASM_REQUIRED");
			result.put("ids", ids);
			result.put("count", ids.size());
			return result;
		});
	}

	public static String typeName(Integer type)
	{
		return TYPES.entrySet().stream().filter(e -> e.getValue().equals(type)).map(Map.Entry::getKey).findFirst().orElse(null);
	}

	private static String stateName(Integer state)
	{
		return STATES.entrySet().stream().filter(e -> e.getValue().equals(state)).map(Map.Entry::getKey).findFirst().orElse(null);
	}

	private static String trim(String value)
	{
		return value == null || value.isBlank() ? null : value.strip();
	}
}
