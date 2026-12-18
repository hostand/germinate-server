package jhi.germinate.resource;

import jhi.germinate.server.database.codegen.tables.pojos.ViewTableTraits;

/**
 * COUSIN: a trait of the traits table with what the user can do with it (data curators and administrators only, else
 * not given). editLocked, deleteLocked: why not (CousinVariableEdit.Lock), nothing when they can.
 */
public class ViewTableTraitsWithAccess extends ViewTableTraits
{
	private String  editLocked;
	private String  deleteLocked;
	/** The name of the trait this one holds the observation dates of */
	private String  observationDateOf;
	/** The values and GeoTIFFs of the trait and of its observation date */
	private Integer usedCount;

	public String getEditLocked()
	{
		return editLocked;
	}

	public void setEditLocked(String editLocked)
	{
		this.editLocked = editLocked;
	}

	public String getDeleteLocked()
	{
		return deleteLocked;
	}

	public void setDeleteLocked(String deleteLocked)
	{
		this.deleteLocked = deleteLocked;
	}

	public String getObservationDateOf()
	{
		return observationDateOf;
	}

	public void setObservationDateOf(String observationDateOf)
	{
		this.observationDateOf = observationDateOf;
	}

	public Integer getUsedCount()
	{
		return usedCount;
	}

	public void setUsedCount(Integer usedCount)
	{
		this.usedCount = usedCount;
	}
}
