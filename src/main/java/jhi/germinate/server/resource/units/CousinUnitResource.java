package jhi.germinate.server.resource.units;

import jakarta.ws.rs.*;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.core.*;
import jhi.germinate.resource.enums.UserType;
import jhi.germinate.server.*;
import jhi.germinate.server.database.codegen.tables.records.UnitsRecord;
import jhi.germinate.server.resource.ContextResource;
import jhi.germinate.server.util.*;
import org.jooq.*;
import org.jooq.Record;
import org.jooq.impl.DSL;

import java.sql.*;
import java.util.*;

import static jhi.germinate.server.database.codegen.tables.Climates.CLIMATES;
import static jhi.germinate.server.database.codegen.tables.Phenotypes.PHENOTYPES;
import static jhi.germinate.server.database.codegen.tables.Units.UNITS;

/**
 * COUSIN: the units of the traits and climates. Data curators list and add them, admins also change and delete them.
 * Refused: 400 { error: NAME_REQUIRED | NAME_TOO_LONG | ABBREVIATION_REQUIRED | ABBREVIATION_TOO_LONG }, 404,
 * 409 { error: NAME_EXISTS | IN_USE }, IN_USE with the number of traits and climates.
 */
@Path("unit")
@Secured(UserType.DATA_CURATOR)
@Produces(MediaType.APPLICATION_JSON)
public class CousinUnitResource extends ContextResource
{
	private static final int NAME_MAX         = 255;
	private static final int ABBREVIATION_MAX = 10;

	private static final Field<Integer> TRAIT_COUNT   = DSL.field(DSL.selectCount().from(PHENOTYPES).where(PHENOTYPES.UNIT_ID.eq(UNITS.ID))).as("trait_count");
	private static final Field<Integer> CLIMATE_COUNT = DSL.field(DSL.selectCount().from(CLIMATES).where(CLIMATES.UNIT_ID.eq(UNITS.ID))).as("climate_count");

	/** What is sent to create or change a unit */
	public static class UnitContent
	{
		public String unitName;
		public String unitAbbreviation;
		public String unitDescription;
	}

	@GET
	public List<Map<String, Object>> getUnits()
			throws SQLException
	{
		try (Connection conn = Database.getConnection())
		{
			return select(Database.getContext(conn), DSL.noCondition());
		}
	}

	@POST
	@Consumes(MediaType.APPLICATION_JSON)
	public Response postUnit(UnitContent content)
			throws SQLException
	{
		Response invalid = validate(content);
		if (invalid != null)
			return invalid;

		try (Connection conn = Database.getConnection())
		{
			DSLContext context = Database.getContext(conn);
			Response taken = checkTaken(context, content, null);
			if (taken != null)
				return taken;

			UnitsRecord unit = context.newRecord(UNITS);
			unit.setUnitName(content.unitName);
			unit.setUnitAbbreviation(content.unitAbbreviation);
			unit.setUnitDescription(content.unitDescription);
			unit.store();
			return Response.ok(select(context, UNITS.ID.eq(unit.getId())).get(0)).build();
		}
	}

	/** Name, abbreviation and description, also of a unit in use (admins) */
	@PUT
	@Path("/{unitId:\\d+}")
	@Secured(UserType.ADMIN)
	@Consumes(MediaType.APPLICATION_JSON)
	public Response putUnit(@PathParam("unitId") Integer unitId, UnitContent content)
			throws SQLException
	{
		Response invalid = validate(content);
		if (invalid != null)
			return invalid;

		try (Connection conn = Database.getConnection())
		{
			DSLContext context = Database.getContext(conn);
			List<Map<String, Object>> units = select(context, UNITS.ID.eq(unitId));
			if (units.isEmpty())
				return Response.status(Response.Status.NOT_FOUND).build();

			Response taken = checkTaken(context, content, unitId);
			if (taken != null)
				return taken;

			context.update(UNITS)
				   .set(UNITS.UNIT_NAME, content.unitName)
				   .set(UNITS.UNIT_ABBREVIATION, content.unitAbbreviation)
				   .set(UNITS.UNIT_DESCRIPTION, content.unitDescription)
				   .where(UNITS.ID.eq(unitId))
				   .execute();
			return Response.ok(select(context, UNITS.ID.eq(unitId)).get(0)).build();
		}
	}

	/** Only a unit nothing uses: the database would silently leave its traits without a unit (admins) */
	@DELETE
	@Path("/{unitId:\\d+}")
	@Secured(UserType.ADMIN)
	public Response deleteUnit(@PathParam("unitId") Integer unitId)
			throws SQLException
	{
		try (Connection conn = Database.getConnection())
		{
			DSLContext context = Database.getContext(conn);
			int deleted = context.deleteFrom(UNITS)
								 .where(UNITS.ID.eq(unitId))
								 .and(DSL.notExists(DSL.selectOne().from(PHENOTYPES).where(PHENOTYPES.UNIT_ID.eq(UNITS.ID))))
								 .and(DSL.notExists(DSL.selectOne().from(CLIMATES).where(CLIMATES.UNIT_ID.eq(UNITS.ID))))
								 .execute();
			if (deleted > 0)
				return Response.ok(true).build();

			List<Map<String, Object>> units = select(context, UNITS.ID.eq(unitId));
			return units.isEmpty() ? Response.status(Response.Status.NOT_FOUND).build() : inUse(units.get(0));
		}
	}

	private static List<Map<String, Object>> select(DSLContext context, Condition condition)
	{
		List<Map<String, Object>> result = new ArrayList<>();
		for (Record r : context.select(UNITS.ID, UNITS.UNIT_NAME, UNITS.UNIT_ABBREVIATION, UNITS.UNIT_DESCRIPTION, TRAIT_COUNT, CLIMATE_COUNT)
							   .from(UNITS)
							   .where(condition)
							   .orderBy(UNITS.UNIT_NAME, UNITS.ID))
		{
			// The keys of the trait and climate tables
			Map<String, Object> u = new LinkedHashMap<>();
			u.put("unitId", r.get(UNITS.ID));
			u.put("unitName", r.get(UNITS.UNIT_NAME));
			u.put("unitAbbreviation", r.get(UNITS.UNIT_ABBREVIATION));
			u.put("unitDescription", r.get(UNITS.UNIT_DESCRIPTION));
			u.put("traitCount", r.get(TRAIT_COUNT));
			u.put("climateCount", r.get(CLIMATE_COUNT));
			result.add(u);
		}
		return result;
	}

	/** Trims the content; the answer to give when it can't be saved, or null */
	private static Response validate(UnitContent content)
	{
		if (content == null)
			return error(Response.Status.BAD_REQUEST, "NAME_REQUIRED");

		content.unitName = trim(content.unitName);
		content.unitAbbreviation = trim(content.unitAbbreviation);
		content.unitDescription = trim(content.unitDescription);

		if (content.unitName == null)
			return error(Response.Status.BAD_REQUEST, "NAME_REQUIRED");
		if (content.unitName.length() > NAME_MAX)
			return error(Response.Status.BAD_REQUEST, "NAME_TOO_LONG");
		if (content.unitAbbreviation == null)
			return error(Response.Status.BAD_REQUEST, "ABBREVIATION_REQUIRED");
		if (content.unitAbbreviation.length() > ABBREVIATION_MAX)
			return error(Response.Status.BAD_REQUEST, "ABBREVIATION_TOO_LONG");
		return null;
	}

	/** The name, compared without case (the collation), is unique, and so the name + abbreviation; an abbreviation may repeat under another name */
	private static Response checkTaken(DSLContext context, UnitContent content, Integer unitId)
	{
		Condition other = unitId == null ? DSL.noCondition() : UNITS.ID.ne(unitId);
		if (context.fetchExists(UNITS, UNITS.UNIT_NAME.eq(content.unitName).and(other)))
			return error(Response.Status.CONFLICT, "NAME_EXISTS");
		return null;
	}

	private static Response inUse(Map<String, Object> unit)
	{
		return Response.status(Response.Status.CONFLICT)
					   .entity(Map.of("error", "IN_USE", "traitCount", unit.get("traitCount"), "climateCount", unit.get("climateCount")))
					   .build();
	}

	private static Response error(Response.Status status, String code)
	{
		return Response.status(status).entity(Map.of("error", code)).build();
	}

	private static String trim(String value)
	{
		return value == null || value.isBlank() ? null : value.strip();
	}
}
