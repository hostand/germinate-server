package jhi.germinate.resource;

import com.google.gson.Gson;
import com.google.gson.annotations.SerializedName;
import jhi.germinate.server.database.codegen.tables.pojos.ViewTableClimates;
import jhi.germinate.server.database.pojo.TraitRestrictions;
import jhi.germinate.server.util.CousinVariableEdit;
import org.jooq.*;

import java.util.*;

/**
 * COUSIN: a climate of the climates table with its constraints (minimum, maximum, categories), as a trait has them. The
 * generated classes (germinate-codegen) do not know the column climates.restrictions: the rows of the view are read into
 * this class instead, the column (JSON, as phenotypes.restrictions) given as its text.
 */
public class ViewTableClimatesWithRestrictions extends ViewTableClimates
{
	private static final Gson GSON = new Gson();

	// Not named as the column: jOOQ would set it directly (no conversion from JSON; see of()). In the JSON of the server
	// (Gson: the fields) its name is climateRestrictions, as traitRestrictions of a trait
	@SerializedName("climateRestrictions")
	private TraitRestrictions restrictions;

	// What the user can do with it (data curators and administrators only, else not given), as ViewTableTraitsWithAccess
	private String  editLocked;
	private String  deleteLocked;
	private Integer usedCount;

	/**
	 * The rows of a query of the climates (the columns of view_table_climates and climate_restrictions) as climates with
	 * their constraints: the known columns mapped as usual, the constraints set from their column (jOOQ does not map a
	 * column the generated classes do not know)
	 */
	public static List<ViewTableClimatesWithRestrictions> of(Result<? extends org.jooq.Record> records)
	{
		List<ViewTableClimatesWithRestrictions> result = new ArrayList<>();
		Field<?> column = records.field("climate_restrictions");
		for (org.jooq.Record record : records)
		{
			ViewTableClimatesWithRestrictions climate = record.into(ViewTableClimatesWithRestrictions.class);
			climate.setClimateRestrictions(column == null ? null : record.get(column));
			result.add(climate);
		}
		return result;
	}

	public void setAccess(CousinVariableEdit.Access access)
	{
		this.editLocked = access.editLock == null ? null : access.editLock.name();
		this.deleteLocked = access.deleteLock == null ? null : access.deleteLock.name();
		this.usedCount = access.valueCount + access.geotiffCount;
	}

	public TraitRestrictions getClimateRestrictions()
	{
		return restrictions;
	}

	/**
	 * The column climate_restrictions as read from the database (its JSON text, or nothing)
	 */
	public void setClimateRestrictions(Object value)
	{
		if (value == null)
		{
			this.restrictions = null;
			return;
		}
		String json = value.toString().trim();
		try
		{
			this.restrictions = json.isEmpty() || json.equals("null") ? null : GSON.fromJson(json, TraitRestrictions.class);
		}
		catch (Exception e)
		{
			this.restrictions = null;
		}
	}
}
