package jhi.germinate.server.util;

import com.google.gson.*;
import jakarta.ws.rs.core.Response;
import jhi.germinate.resource.enums.*;
import jhi.germinate.server.AuthenticationFilter;
import jhi.germinate.server.database.pojo.TraitRestrictions;
import jhi.germinate.server.resource.images.ImageResource;
import org.jooq.*;
import org.jooq.Record;
import org.jooq.impl.DSL;

import java.io.File;
import java.util.*;

/**
 * COUSIN: the traits and the climates created, changed and deleted by the data curators and admins, the same rules for
 * both. With recorded values (of any dataset, also those the user can't see) a variable can't be deleted and its data
 * type can't change: the foreign keys would delete the values with it. Nor can it be deleted with a GeoTIFF linked to
 * it, which is data of a dataset and has no foreign key.
 * A data curator changes and deletes only those they created, while without values; an administrator all of them.
 * A trait that is not a date is created with its observation date, a date trait: its name followed by "Observation Date",
 * its short name by _OD. Both are renamed and deleted together, the date never on its own; a short name typed can't end
 * with _OD. The climates have none (each value has its date).
 * Several merged into one (administrators): only those alike, see merge().
 * Sent: { name, shortName, description, datatype, unitId, restrictions: { min, max, categories }, isTimeseries (traits) },
 * a change only with the fields to change (null: removed).
 */
public enum CousinVariableEdit
{
	TRAIT("phenotypes", "phenotypedata", "phenotype_id", "phenotype_value", "trialsetup_id"),
	CLIMATE("climates", "climatedata", "climate_id", "climate_value", "dataset_id", "location_id", "recording_date");

	private static final int          NAME_MAX       = 255;
	private static final int          SHORT_NAME_MAX = 20;
	private static final List<String> DATATYPES      = List.of("numeric", "text", "categorical", "date");
	/** The date trait with the observation dates of a trait: its short name followed by this */
	private static final String       DATE_SUFFIX    = "_OD";
	private static final String       DATE_NAME      = " Observation Date";

	private static final Field<Integer> ID           = DSL.field(DSL.name("id"), Integer.class);
	private static final Field<String>  NAME         = DSL.field(DSL.name("name"), String.class);
	private static final Field<String>  SHORT_NAME   = DSL.field(DSL.name("short_name"), String.class);
	private static final Field<String>  DESCRIPTION  = DSL.field(DSL.name("description"), String.class);
	private static final Field<String>  DATATYPE     = DSL.field(DSL.name("datatype"), String.class);
	private static final Field<JSON>    RESTRICTIONS = DSL.field(DSL.name("restrictions"), JSON.class);
	private static final Field<Integer> UNIT_ID      = DSL.field(DSL.name("unit_id"), Integer.class);
	private static final Field<Boolean> TIMESERIES   = DSL.field(DSL.name("is_timeseries"), Boolean.class);
	private static final Field<Integer> CREATED_BY   = DSL.field(DSL.name("created_by"), Integer.class);
	private static final Field<Integer> FOREIGN_ID   = DSL.field(DSL.name("foreign_id"), Integer.class);
	/** The upload templates: their items have a phenotype_id or a climate_id, as the data (dataId) */
	private static final Table<Record>  TEMPLATE_ITEMS = DSL.table(DSL.name("templateitems"));
	private static final Field<Integer> TEMPLATE_ID    = DSL.field(DSL.name("template_id"), Integer.class);

	private final String         tableName;
	private final Table<Record>  table;
	private final Table<Record>  data;
	private final Field<Integer> dataId;
	private final Field<String>  dataValue;
	/** What a value is of: the plot of a trait; the place and time of a climate */
	private final List<Field<?>> dataSubject = new ArrayList<>();

	CousinVariableEdit(String table, String data, String dataId, String dataValue, String... dataSubject)
	{
		this.tableName = table;
		this.table = DSL.table(DSL.name(table));
		this.data = DSL.table(DSL.name(data));
		this.dataId = DSL.field(DSL.name(dataId), Integer.class);
		this.dataValue = DSL.field(DSL.name(dataValue), String.class);
		for (String column : dataSubject)
			this.dataSubject.add(DSL.field(DSL.name(column)));
	}

	/** Why a variable can't be changed or deleted by a user */
	public enum Lock
	{
		/** The observation date of another trait: goes with it */
		OBSERVATION_DATE,
		/** Values, or a GeoTIFF linked */
		IN_USE,
		/** A data curator, not its creator */
		NOT_CREATOR,
		/** In an upload template (templateitems): deleted only once taken out of them */
		IN_TEMPLATE
	}

	/** What a user can do with a variable (a lock null: they can); the counts include those of its observation date */
	public static class Access
	{
		public Lock   editLock;
		public Lock   deleteLock;
		public String observationDateOf;
		public int    valueCount;
		public int    geotiffCount;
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

	private static RefusedException conflict(String code)
	{
		return new RefusedException(Response.Status.CONFLICT, Map.of("error", code));
	}

	private Response answer(DSLContext context, java.util.function.Function<DSLContext, Object> action)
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

	public Response get(DSLContext context, AuthenticationFilter.UserDetails user, Integer id)
	{
		return answer(context, tx -> read(tx, user, id));
	}

	public Access access(DSLContext tx, AuthenticationFilter.UserDetails user, Integer id)
	{
		Record r = tx.select(ID, NAME, SHORT_NAME, DATATYPE, CREATED_BY).from(table).where(ID.eq(id)).fetchOne();
		if (r == null)
			throw new RefusedException(Response.Status.NOT_FOUND, null);

		Access result = new Access();
		List<Integer> ids = new ArrayList<>(observationDates(tx, r));
		ids.add(id);
		result.valueCount = valueCount(tx, ids);
		result.geotiffCount = geotiffCount(tx, ids);
		result.observationDateOf = observationDateOf(tx, r);

		boolean used = result.valueCount + result.geotiffCount > 0;
		boolean admin = user.isAtLeast(UserType.ADMIN);
		if (result.observationDateOf != null)
			result.editLock = result.deleteLock = Lock.OBSERVATION_DATE;
		else if (used)
		{
			result.deleteLock = Lock.IN_USE;
			result.editLock = admin ? null : Lock.IN_USE;
		}
		else if (!admin && !Objects.equals(r.get(CREATED_BY), user.getId()))
			result.editLock = result.deleteLock = Lock.NOT_CREATOR;
		if (result.deleteLock == null && tx.fetchExists(TEMPLATE_ITEMS, dataId.eq(id)))
			result.deleteLock = Lock.IN_TEMPLATE;
		return result;
	}

	/** Not 403: the page logs the user out on it */
	private static void check(Lock lock, Access access)
	{
		if (lock != null)
			throw new RefusedException(Response.Status.CONFLICT, Map.of("error", lock.name(), "valueCount", access.valueCount, "geotiffCount", access.geotiffCount));
	}

	/** The date traits with the observation dates of a trait; none when another trait has its short name (whose they are is not known) */
	private List<Integer> observationDates(DSLContext tx, Record trait)
	{
		String shortName = strip(trait.get(SHORT_NAME));
		if (shortName == null || !hasDate(trait.get(DATATYPE))
			|| tx.fetchExists(table, SHORT_NAME.eq(shortName).and(DATATYPE.ne("date")).and(ID.ne(trait.get(ID)))))
			return List.of();
		return tx.select(ID).from(table).where(SHORT_NAME.eq(shortName + DATE_SUFFIX)).and(DATATYPE.eq("date")).fetchInto(Integer.class);
	}

	/** The name of the trait a date trait holds the observation dates of, or null */
	private String observationDateOf(DSLContext tx, Record date)
	{
		String shortName = strip(date.get(SHORT_NAME));
		if (this != TRAIT || !"date".equals(date.get(DATATYPE)) || !isDateShortName(shortName))
			return null;
		return tx.select(NAME).from(table)
				 .where(SHORT_NAME.eq(shortName.substring(0, shortName.length() - DATE_SUFFIX.length())))
				 .and(DATATYPE.ne("date"))
				 .limit(1)
				 .fetchOne(NAME);
	}

	private static boolean isDateShortName(String shortName)
	{
		return shortName != null && shortName.toUpperCase(Locale.ROOT).endsWith(DATE_SUFFIX);
	}

	/** Whether a variable of this type comes with an observation date */
	private boolean hasDate(String datatype)
	{
		return this == TRAIT && !"date".equals(datatype);
	}

	/** The observation date of a trait. A date trait with its short name that is there already is its date: nothing added */
	private void createDate(DSLContext tx, String name, String shortName, Integer createdBy)
	{
		List<String> there = tx.select(DATATYPE).from(table).where(SHORT_NAME.eq(shortName + DATE_SUFFIX)).fetchInto(String.class);
		if (there.contains("date"))
			return;
		if (!there.isEmpty())
			throw conflict("SHORT_NAME_EXISTS");

		Map<Field<?>, Object> values = new LinkedHashMap<>();
		values.put(NAME, name + DATE_NAME);
		values.put(SHORT_NAME, shortName + DATE_SUFFIX);
		values.put(DATATYPE, "date");
		values.put(TIMESERIES, false);
		values.put(CREATED_BY, createdBy);
		tx.insertInto(table).set(values).execute();
	}

	public Response create(DSLContext context, AuthenticationFilter.UserDetails user, JsonObject content)
	{
		return answer(context, tx -> {
			if (content == null)
				throw invalid("NAME_REQUIRED");

			String datatype = datatype(content);
			TraitRestrictions restrictions = restrictions(content, datatype);

			Map<Field<?>, Object> values = new LinkedHashMap<>();
			String name = name(content, hasDate(datatype));
			String shortName = shortName(tx, content, null);
			// Without users (no authentication) nobody is the creator
			Integer createdBy = user.getId() == null || user.getId() < 0 ? null : user.getId();
			values.put(NAME, name);
			values.put(SHORT_NAME, shortName);
			values.put(DESCRIPTION, text(content, "description"));
			values.put(DATATYPE, datatype);
			values.put(UNIT_ID, unit(tx, content, datatype));
			values.put(RESTRICTIONS, toJson(restrictions));
			if (this == TRAIT)
				values.put(TIMESERIES, timeseries(content));
			values.put(CREATED_BY, createdBy);

			tx.insertInto(table).set(values).execute();
			Integer id = tx.lastID().intValue();
			if (hasDate(datatype))
				createDate(tx, name, shortName, createdBy);
			return read(tx, user, id);
		});
	}

	public Response update(DSLContext context, AuthenticationFilter.UserDetails user, Integer id, JsonObject content)
	{
		List<String> paths = new ArrayList<>();
		Response result = answer(context, tx -> {
			if (content == null)
				throw invalid("NAME_REQUIRED");

			Record current = lock(tx, id);
			List<Integer> dates = lockDates(tx, current);
			Access access = access(tx, user, id);
			check(access.editLock, access);

			String currentType = current.get(DATATYPE);
			String datatype = content.has("datatype") ? datatype(content) : currentType;
			boolean typeChanged = !datatype.equals(currentType);
			int valueCount = valueCount(tx, List.of(id));
			// Changed to a date: its observation date is deleted, so that one must be empty too
			boolean dateUsed = !hasDate(datatype) && !dates.isEmpty() && valueCount(tx, dates) + geotiffCount(tx, dates) > 0;
			if (typeChanged && (valueCount > 0 || dateUsed))
				throw new RefusedException(Response.Status.CONFLICT, Map.of("error", "HAS_VALUES", "valueCount", access.valueCount));

			Map<Field<?>, Object> values = new LinkedHashMap<>();
			values.put(DATATYPE, datatype);
			String oldName = current.get(NAME);
			String newName = oldName;
			// Not changed: left as it is
			if (content.has("name") && !Objects.equals(strip(text(content, "name")), strip(oldName)))
				values.put(NAME, newName = name(content, hasDate(datatype)));
			else if (typeChanged && hasDate(datatype) && oldName.length() > NAME_MAX - DATE_NAME.length())
				throw invalid("NAME_TOO_LONG");
			if (content.has("description"))
				values.put(DESCRIPTION, text(content, "description"));
			if (this == TRAIT && content.has("isTimeseries"))
				values.put(TIMESERIES, timeseries(content));

			// Dates and categories have no unit
			if (content.has("unitId"))
				values.put(UNIT_ID, unit(tx, content, datatype));
			else if (!acceptsUnit(datatype))
				values.put(UNIT_ID, null);

			TraitRestrictions before = fromJson(current.get(RESTRICTIONS));
			if (content.has("restrictions"))
			{
				TraitRestrictions after = restrictions(content, datatype);
				int outside = valueCount == 0 ? 0 : newlyOutside(tx, id, before, after);
				if (outside > 0)
					throw new RefusedException(Response.Status.CONFLICT, Map.of("error", "VALUES_OUTSIDE", "distinctValueCount", outside));
				values.put(RESTRICTIONS, toJson(after));
			}
			else if (typeChanged)
			{
				// Limits and categories belong to their data type
				values.put(RESTRICTIONS, null);
			}

			String oldShortName = current.get(SHORT_NAME);
			String newShortName = strip(oldShortName);
			if (content.has("shortName") && !Objects.equals(newShortName, strip(text(content, "shortName"))))
				values.put(SHORT_NAME, newShortName = shortName(tx, content, id));

			if (typeChanged && !hasDate(datatype))
				dates.forEach(date -> remove(tx, date, paths));
			else if (typeChanged && !hasDate(currentType) && this == TRAIT)
			{
				if (newShortName == null)
					throw invalid("SHORT_NAME_REQUIRED");
				if (isDateShortName(newShortName))
					throw invalid("SHORT_NAME_SUFFIX");
				if (newShortName.length() > SHORT_NAME_MAX)
					throw invalid("SHORT_NAME_TOO_LONG");
				createDate(tx, newName, newShortName, current.get(CREATED_BY));
			}
			else if (!dates.isEmpty())
				renameDates(tx, dates, oldName, newName, strip(oldShortName), newShortName);

			tx.update(table).set(values).where(ID.eq(id)).execute();
			return read(tx, user, id);
		});
		if (result.getStatus() == Response.Status.OK.getStatusCode())
			deleteImageFiles(context, paths);
		return result;
	}

	/** With its observation date */
	public Response delete(DSLContext context, AuthenticationFilter.UserDetails user, Integer id)
	{
		List<String> paths = new ArrayList<>();
		Response result = answer(context, tx -> {
			List<Integer> dates = lockDates(tx, lock(tx, id));
			Access access = access(tx, user, id);
			check(access.deleteLock, access);

			dates.forEach(date -> remove(tx, date, paths));
			remove(tx, id, paths);
			return true;
		});

		// Only once it is really deleted
		if (result.getStatus() == Response.Status.OK.getStatusCode())
			deleteImageFiles(context, paths);
		return result;
	}

	/**
	 * Several variables merged into one of them: their values, GeoTIFFs, images, links, attributes (those it does not have)
	 * and synonyms go to it, their names and short names become synonyms of it and they are deleted. All or nothing.
	 * Refused: of another data type or unit; with values its constraints do not take; with values of the same plot (trait)
	 * or the same place and time (climate), which one is right is not known. The observation dates of the traits are merged
	 * with them, never on their own (but the several dates of one trait).
	 */
	public Response merge(DSLContext context, AuthenticationFilter.UserDetails user, Integer preferredId, List<Integer> otherIds)
	{
		List<String> paths = new ArrayList<>();
		Response result = answer(context, tx -> {
			Set<Integer> others = new TreeSet<>();
			if (otherIds != null)
				otherIds.stream().filter(Objects::nonNull).forEach(others::add);
			others.remove(preferredId);
			if (preferredId == null || others.isEmpty())
				throw invalid("SELECTION_INVALID");
			Set<Integer> all = new TreeSet<>(others);
			all.add(preferredId);

			Map<Integer, Record> selected = new TreeMap<>();
			tx.select(ID, NAME, SHORT_NAME, DATATYPE, UNIT_ID, RESTRICTIONS).from(table)
											  .where(ID.in(all)).orderBy(ID).forUpdate().forEach(r -> selected.put(r.get(ID), r));
			if (selected.size() != all.size())
				throw new RefusedException(Response.Status.NOT_FOUND, null);
			Record preferred = selected.get(preferredId);
			String datatype = preferred.get(DATATYPE);

			Set<String> shortNames = new TreeSet<>(String.CASE_INSENSITIVE_ORDER);
			selected.values().stream().map(r -> strip(r.get(SHORT_NAME))).filter(Objects::nonNull).forEach(shortNames::add);
			if (shortNames.size() > 1 && selected.values().stream().anyMatch(r -> observationDateOf(tx, r) != null))
				throw conflict("OBSERVATION_DATE");
			if (selected.values().stream().anyMatch(r -> !datatype.equals(r.get(DATATYPE))))
				throw conflict("DATATYPE_DIFFERENT");
			if (acceptsUnit(datatype) && selected.values().stream().anyMatch(r -> !Objects.equals(r.get(UNIT_ID), preferred.get(UNIT_ID))))
				throw conflict("UNIT_DIFFERENT");

			TraitRestrictions restrictions = fromJson(preferred.get(RESTRICTIONS));
			Set<String> outside = new HashSet<>();
			for (Integer id : others)
			{
				TraitRestrictions own = fromJson(selected.get(id).get(RESTRICTIONS));
				tx.selectDistinct(dataValue).from(data).where(dataId.eq(id)).fetchInto(String.class).stream()
				  .filter(v -> v != null && !v.isBlank())
				  .map(String::strip)
				  .filter(v -> !fits(v, restrictions) || !sameCategory(v, own, restrictions))
				  .forEach(outside::add);
			}
			if (!outside.isEmpty())
				throw new RefusedException(Response.Status.CONFLICT, Map.of("error", "VALUES_OUTSIDE", "count", outside.size()));
			checkOverlap(tx, all, "VALUES_OVERLAP");

			if (hasDate(datatype))
				mergeDates(tx, preferred, all, shortNames, paths);
			absorb(tx, preferredId, others, paths);
			return read(tx, user, preferredId);
		});
		if (result.getStatus() == Response.Status.OK.getStatusCode())
			deleteImageFiles(context, paths);
		return result;
	}

	/** Values of several of the variables for the same plot, or place and time */
	private void checkOverlap(DSLContext tx, Collection<Integer> ids, String code)
	{
		int count = tx.fetchCount(DSL.select(dataSubject).from(data).where(dataId.in(ids)).groupBy(dataSubject).having(DSL.countDistinct(dataId).gt(1)));
		if (count > 0)
			throw new RefusedException(Response.Status.CONFLICT, Map.of("error", code, "count", count));
	}

	/** The observation dates of merged traits: one, that of the trait kept (it takes the one of another trait when it has none) */
	private void mergeDates(DSLContext tx, Record preferred, Set<Integer> merged, Set<String> shortNames, List<String> paths)
	{
		String shortName = strip(preferred.get(SHORT_NAME));
		List<Integer> dates = new ArrayList<>();
		boolean own = false;
		for (String name : shortNames)
		{
			List<Integer> found = tx.select(ID).from(table).where(SHORT_NAME.eq(name + DATE_SUFFIX)).and(DATATYPE.eq("date")).orderBy(ID).forUpdate().fetchInto(Integer.class);
			if (found.isEmpty())
				continue;
			if (name.equalsIgnoreCase(shortName))
			{
				// The one kept comes first
				dates.addAll(0, found);
				own = true;
			}
			// A trait not merged has this short name too: whose dates they are is not known
			else if (tx.fetchExists(table, SHORT_NAME.eq(name).and(DATATYPE.ne("date")).and(ID.notIn(merged))))
				throw conflict("OBSERVATION_DATE_SHARED");
			else
				dates.addAll(found);
		}
		if (dates.isEmpty())
			return;

		checkOverlap(tx, dates, "DATES_OVERLAP");
		Integer kept = dates.get(0);
		if (!own)
		{
			if (shortName == null)
				throw conflict("SHORT_NAME_REQUIRED");
			if (shortName.length() > SHORT_NAME_MAX)
				throw conflict("SHORT_NAME_TOO_LONG");
			if (tx.fetchExists(table, SHORT_NAME.eq(shortName + DATE_SUFFIX)))
				throw conflict("SHORT_NAME_EXISTS");
		}
		absorb(tx, kept, dates.subList(1, dates.size()), paths);
		if (!own)
		{
			tx.update(table).set(SHORT_NAME, shortName + DATE_SUFFIX).where(ID.eq(kept)).execute();
			String name = preferred.get(NAME) + DATE_NAME;
			if (name.length() <= NAME_MAX)
				tx.update(table).set(NAME, name).where(ID.eq(kept)).execute();
		}
	}

	/** Everything of the others given to the one kept, the others deleted */
	private void absorb(DSLContext tx, Integer kept, Collection<Integer> others, List<String> paths)
	{
		if (others.isEmpty())
			return;

		tx.update(data).set(dataId, kept).where(dataId.in(others)).execute();
		tx.update(DSL.table(DSL.name("mapoverlays"))).set(FOREIGN_ID, kept)
		  .where(FOREIGN_ID.in(others)).and(DSL.field(DSL.name("reference_table"), String.class).eq(tableName)).execute();

		Table<Record> attributes = DSL.table(DSL.name("attributedata"));
		Field<Integer> attributeId = DSL.field(DSL.name("attribute_id"), Integer.class);
		for (Integer other : others)
		{
			tx.update(DSL.table(DSL.name("images"))).set(FOREIGN_ID, kept).where(linked("imagetype_id", "imagetypes", "reference_table", other)).execute();
			tx.update(DSL.table(DSL.name("links"))).set(FOREIGN_ID, kept).where(linked("linktype_id", "linktypes", "target_table", other)).execute();
			// The attributes the one kept has already stay as they are
			List<Integer> there = tx.selectDistinct(attributeId).from(attributes).where(linked("attribute_id", "attributes", "target_table", kept)).fetchInto(Integer.class);
			tx.update(attributes).set(FOREIGN_ID, kept).where(linked("attribute_id", "attributes", "target_table", other)).and(attributeId.notIn(there)).execute();
			// Templates: the one kept takes the place of the other; where it is already there, the other just goes
			List<Integer> withKept = tx.selectDistinct(TEMPLATE_ID).from(TEMPLATE_ITEMS).where(dataId.eq(kept)).fetchInto(Integer.class);
			tx.deleteFrom(TEMPLATE_ITEMS).where(dataId.eq(other)).and(TEMPLATE_ID.in(withKept)).execute();
			tx.update(TEMPLATE_ITEMS).set(dataId, kept).where(dataId.eq(other)).execute();
			// The observation dates of a template only (V4.26.12.18.300): gone where the one kept is, else of the one kept
			if (this == TRAIT)
			{
				Field<Integer> dateOf = DSL.field(DSL.name("dateof_phenotype_id"), Integer.class);
				tx.deleteFrom(TEMPLATE_ITEMS).where(dateOf.eq(other)).and(TEMPLATE_ID.in(withKept)).execute();
				tx.update(TEMPLATE_ITEMS).set(dateOf, kept).where(dateOf.eq(other)).execute();
			}
		}
		addSynonyms(tx, kept, others);
		others.forEach(other -> remove(tx, other, paths));
	}

	/** The names, short names and synonyms of the others, as synonyms of the one kept */
	private void addSynonyms(DSLContext tx, Integer kept, Collection<Integer> others)
	{
		Integer type = tx.select(ID).from(DSL.table(DSL.name("synonymtypes"))).where(DSL.field(DSL.name("target_table"), String.class).eq(tableName))
						 .orderBy(ID).limit(1).fetchOne(ID);
		if (type == null)
			return;

		Table<Record> synonyms = DSL.table(DSL.name("synonyms"));
		Field<Integer> typeId = DSL.field(DSL.name("synonymtype_id"), Integer.class);
		Field<JSON> column = DSL.field(DSL.name("synonyms"), JSON.class);

		// Each once, whatever its capitals
		Map<String, String> names = new LinkedHashMap<>();
		List<Integer> ids = new ArrayList<>();
		ids.add(kept);
		ids.addAll(others);
		for (Integer id : ids)
		{
			List<String> found = new ArrayList<>();
			if (!id.equals(kept))
			{
				Record r = tx.select(NAME, SHORT_NAME).from(table).where(ID.eq(id)).fetchOne();
				found.add(r.get(NAME));
				found.add(r.get(SHORT_NAME));
			}
			for (JSON json : tx.select(column).from(synonyms).where(typeId.eq(type)).and(FOREIGN_ID.eq(id)).orderBy(ID).fetch(column))
			{
				String[] values = json == null ? null : new Gson().fromJson(json.data(), String[].class);
				if (values != null)
					found.addAll(Arrays.asList(values));
			}
			found.stream().map(CousinVariableEdit::strip).filter(Objects::nonNull).forEach(n -> names.putIfAbsent(n.toLowerCase(Locale.ROOT), n));
		}
		Record own = tx.select(NAME, SHORT_NAME).from(table).where(ID.eq(kept)).fetchOne();
		for (String name : new String[]{strip(own.get(NAME)), strip(own.get(SHORT_NAME))})
		{
			if (name != null)
				names.remove(name.toLowerCase(Locale.ROOT));
		}

		tx.deleteFrom(synonyms).where(typeId.eq(type)).and(FOREIGN_ID.eq(kept)).execute();
		if (!names.isEmpty())
			tx.insertInto(synonyms).set(FOREIGN_ID, kept).set(typeId, type).set(column, JSON.json(new Gson().toJson(names.values()))).execute();
	}

	/** A variable nothing uses (checked before), with what has no foreign key on it: it would stay for nothing, or for a later one */
	private void remove(DSLContext tx, Integer id, List<String> paths)
	{
		Table<Record> images = DSL.table(DSL.name("images"));
		Condition image = linked("imagetype_id", "imagetypes", "reference_table", id);
		paths.addAll(tx.select(DSL.field(DSL.name("path"), String.class)).from(images).where(image).fetchInto(String.class));
		tx.deleteFrom(images).where(image).execute();
		tx.deleteFrom(DSL.table(DSL.name("attributedata"))).where(linked("attribute_id", "attributes", "target_table", id)).execute();
		tx.deleteFrom(DSL.table(DSL.name("synonyms"))).where(linked("synonymtype_id", "synonymtypes", "target_table", id)).execute();
		tx.deleteFrom(DSL.table(DSL.name("links"))).where(linked("linktype_id", "linktypes", "target_table", id)).execute();
		tx.deleteFrom(table).where(ID.eq(id)).execute();
	}

	private Condition linked(String typeId, String typeTable, String tableColumn, Integer id)
	{
		return FOREIGN_ID.eq(id).and(DSL.field(DSL.name(typeId), Integer.class)
										.in(DSL.select(ID).from(DSL.table(DSL.name(typeTable))).where(DSL.field(DSL.name(tableColumn), String.class).eq(tableName))));
	}

	/** The files of the images, but those another image still shows */
	private static void deleteImageFiles(DSLContext context, List<String> paths)
	{
		File folder = new File(new File(PropertyWatcher.get(ServerProperty.DATA_DIRECTORY_EXTERNAL), "images"), ImageResource.ImageType.database.name());
		for (String path : new HashSet<>(paths))
		{
			if (StringUtils.isEmpty(path) || context.fetchExists(DSL.table(DSL.name("images")), DSL.field(DSL.name("path"), String.class).eq(path)))
				continue;

			File large = new File(folder, path);
			File small = new File(large.getParentFile(), "thumbnail-" + large.getName());
			if (!FileUtils.isSubDirectory(folder, large))
				continue;
			if (large.isFile())
				large.delete();
			if (small.isFile())
				small.delete();
		}
	}

	/** Locked: an import can't add values to it until the end of the transaction */
	private Record lock(DSLContext tx, Integer id)
	{
		Record result = tx.select(ID, NAME, SHORT_NAME, DATATYPE, RESTRICTIONS, CREATED_BY).from(table).where(ID.eq(id)).forUpdate().fetchOne();
		if (result == null)
			throw new RefusedException(Response.Status.NOT_FOUND, null);
		return result;
	}

	private List<Integer> lockDates(DSLContext tx, Record trait)
	{
		List<Integer> result = observationDates(tx, trait);
		if (!result.isEmpty())
			tx.select(ID).from(table).where(ID.in(result)).forUpdate().fetch();
		return result;
	}

	private Map<String, Object> read(DSLContext tx, AuthenticationFilter.UserDetails user, Integer id)
	{
		Record r = tx.select().from(table).where(ID.eq(id)).fetchOne();
		if (r == null)
			throw new RefusedException(Response.Status.NOT_FOUND, null);

		Map<String, Object> result = new LinkedHashMap<>();
		result.put("id", r.get(ID));
		result.put("name", r.get(NAME));
		result.put("shortName", r.get(SHORT_NAME));
		result.put("description", r.get(DESCRIPTION));
		result.put("datatype", r.get(DATATYPE));
		result.put("unitId", r.get(UNIT_ID));
		result.put("restrictions", fromJson(r.get(RESTRICTIONS)));
		if (this == TRAIT)
			result.put("isTimeseries", r.get(TIMESERIES));
		Access access = access(tx, user, id);
		result.put("valueCount", access.valueCount);
		result.put("geotiffCount", access.geotiffCount);
		result.put("observationDateOf", access.observationDateOf);
		result.put("editLocked", access.editLock);
		result.put("deleteLocked", access.deleteLock);
		return result;
	}

	private int valueCount(DSLContext tx, List<Integer> ids)
	{
		return tx.fetchCount(data, dataId.in(ids));
	}

	private int geotiffCount(DSLContext tx, List<Integer> ids)
	{
		return tx.fetchCount(DSL.table(DSL.name("mapoverlays")), FOREIGN_ID.in(ids)
			.and(DSL.field(DSL.name("reference_table"), String.class).eq(tableName))
			.and(DSL.coalesce(DSL.field(DSL.name("is_legend"), Boolean.class), false).eq(false)));
	}

	/** The name of the date only while it is the one given with the trait */
	private void renameDates(DSLContext tx, List<Integer> dates, String oldName, String newName, String oldShortName, String newShortName)
	{
		if (!oldShortName.equals(newShortName))
		{
			if (tx.fetchExists(table, SHORT_NAME.eq(newShortName + DATE_SUFFIX).and(ID.notIn(dates))))
				throw conflict("SHORT_NAME_EXISTS");
			tx.update(table).set(SHORT_NAME, newShortName + DATE_SUFFIX).where(ID.in(dates)).execute();
		}
		if (!oldName.equals(newName))
			tx.update(table).set(NAME, newName + DATE_NAME).where(ID.in(dates)).and(NAME.eq(oldName + DATE_NAME)).execute();
	}

	/** How many distinct values fit the constraints of before and not the new ones (some already fit neither) */
	private int newlyOutside(DSLContext tx, Integer id, TraitRestrictions before, TraitRestrictions after)
	{
		return (int) tx.selectDistinct(dataValue).from(data).where(dataId.eq(id)).fetchInto(String.class).stream()
					   .filter(v -> v != null && !v.isBlank())
					   .filter(v -> fits(v.strip(), before) && !fits(v.strip(), after))
					   .count();
	}

	private static boolean fits(String value, TraitRestrictions restrictions)
	{
		if (restrictions == null)
			return true;

		Double number = number(value);
		if (restrictions.getMin() != null && (number == null || number < restrictions.getMin()))
			return false;
		if (restrictions.getMax() != null && (number == null || number > restrictions.getMax()))
			return false;
		// "2.0" is the category "2", as in the import
		return restrictions.getCategories() == null || Arrays.stream(restrictions.getCategories())
															 .flatMap(Arrays::stream)
															 .anyMatch(c -> c.equals(value) || (number != null && number.equals(number(c))));
	}

	/** Not a code that stands for another category in the other scale (1: "none" in one, "severe" in the other) */
	private static boolean sameCategory(String value, TraitRestrictions from, TraitRestrictions to)
	{
		String before = categoryName(value, from);
		String after = categoryName(value, to);
		return before == null || after == null || before.equalsIgnoreCase(after);
	}

	/** The name of the category of a value, in a scale with codes (else null) */
	private static String categoryName(String value, TraitRestrictions restrictions)
	{
		String[][] categories = restrictions == null ? null : restrictions.getCategories();
		if (categories == null || categories.length < 2)
			return null;
		Double number = number(value);
		for (String[] row : categories)
		{
			for (int i = 0; i < row.length && i < categories[0].length; i++)
			{
				if (row[i].equals(value) || (number != null && number.equals(number(row[i]))))
					return categories[0][i];
			}
		}
		return null;
	}

	private static Double number(String value)
	{
		try
		{
			return Double.valueOf(value);
		}
		catch (NumberFormatException e)
		{
			return null;
		}
	}

	/** With an observation date: room left for the end of its name */
	private static String name(JsonObject content, boolean hasDate)
	{
		String result = strip(text(content, "name"));
		if (result == null)
			throw invalid("NAME_REQUIRED");
		if (result.length() > (hasDate ? NAME_MAX - DATE_NAME.length() : NAME_MAX))
			throw invalid("NAME_TOO_LONG");
		return result;
	}

	private String shortName(DSLContext tx, JsonObject content, Integer id)
	{
		String result = strip(text(content, "shortName"));
		// In capitals, without spaces
		if (result != null)
			result = strip(result.replaceAll("[\\s\\u00A0]+", "").toUpperCase(Locale.ROOT));
		if (result == null)
			throw invalid("SHORT_NAME_REQUIRED");
		if (result.length() > SHORT_NAME_MAX)
			throw invalid("SHORT_NAME_TOO_LONG");
		if (this == TRAIT && isDateShortName(result))
			throw invalid("SHORT_NAME_SUFFIX");
		if (tx.fetchExists(table, SHORT_NAME.eq(result).and(id == null ? DSL.noCondition() : ID.ne(id))))
			throw conflict("SHORT_NAME_EXISTS");
		return result;
	}

	private static String datatype(JsonObject content)
	{
		String result = text(content, "datatype");
		if (!DATATYPES.contains(result == null ? "" : result))
			throw invalid("DATATYPE_INVALID");
		return result;
	}

	private static boolean acceptsUnit(String datatype)
	{
		return "numeric".equals(datatype) || "text".equals(datatype);
	}

	private static Integer unit(DSLContext tx, JsonObject content, String datatype)
	{
		if (isNull(content, "unitId"))
			return null;
		if (!acceptsUnit(datatype))
			throw invalid("UNIT_NOT_ALLOWED");

		Integer result;
		try
		{
			result = content.get("unitId").getAsInt();
		}
		catch (RuntimeException e)
		{
			throw invalid("UNIT_NOT_FOUND");
		}
		if (!tx.fetchExists(DSL.table(DSL.name("units")), ID.eq(result)))
			throw invalid("UNIT_NOT_FOUND");
		return result;
	}

	private static Boolean timeseries(JsonObject content)
	{
		try
		{
			return !isNull(content, "isTimeseries") && content.get("isTimeseries").getAsBoolean();
		}
		catch (RuntimeException e)
		{
			throw invalid("TIMESERIES_INVALID");
		}
	}

	/** Limits for numbers, categories for categories: rows of the same length (the names, then their codes) */
	private static TraitRestrictions restrictions(JsonObject content, String datatype)
	{
		if (isNull(content, "restrictions"))
			return null;

		TraitRestrictions result;
		try
		{
			result = new Gson().fromJson(content.get("restrictions"), TraitRestrictions.class);
		}
		catch (RuntimeException e)
		{
			throw invalid("RESTRICTIONS_INVALID");
		}

		Double min = result.getMin();
		Double max = result.getMax();
		String[][] categories = result.getCategories();
		if (categories != null && categories.length == 0)
			result.setCategories(categories = null);
		if (min == null && max == null && categories == null)
			return null;

		if (((min != null || max != null) && !"numeric".equals(datatype)) || (categories != null && !"categorical".equals(datatype)))
			throw invalid("RESTRICTIONS_NOT_ALLOWED");
		if ((min != null && !Double.isFinite(min)) || (max != null && !Double.isFinite(max)) || (min != null && max != null && min > max))
			throw invalid("RESTRICTIONS_INVALID");
		if (categories != null)
		{
			for (String[] row : categories)
			{
				if (row == null || row.length == 0 || row.length != categories[0].length)
					throw invalid("RESTRICTIONS_INVALID");
				for (int i = 0; i < row.length; i++)
				{
					row[i] = strip(row[i]);
					if (row[i] == null)
						throw invalid("RESTRICTIONS_INVALID");
				}
				if (new HashSet<>(Arrays.asList(row)).size() != row.length)
					throw invalid("RESTRICTIONS_INVALID");
			}
		}
		return result;
	}

	private static TraitRestrictions fromJson(JSON json)
	{
		return json == null ? null : new Gson().fromJson(json.data(), TraitRestrictions.class);
	}

	private static JSON toJson(TraitRestrictions restrictions)
	{
		return restrictions == null ? null : JSON.json(new Gson().toJson(restrictions));
	}

	private static boolean isNull(JsonObject content, String key)
	{
		return !content.has(key) || content.get(key).isJsonNull();
	}

	private static String text(JsonObject content, String key)
	{
		if (isNull(content, key))
			return null;
		if (!content.get(key).isJsonPrimitive())
			throw invalid("INVALID_CONTENT");
		String result = content.get(key).getAsString();
		return result.isBlank() ? null : result;
	}

	private static String strip(String value)
	{
		return value == null || value.isBlank() ? null : value.strip();
	}
}
