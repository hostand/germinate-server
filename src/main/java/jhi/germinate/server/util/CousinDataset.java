package jhi.germinate.server.util;

import jhi.germinate.server.database.codegen.tables.pojos.ViewTableDatasets;

/**
 * COUSIN: a row of view_table_datasets with its creator (datasets.created_by), which the generated pojo does not know:
 * the front shows editing and deleting only to the creator and administrators (see CousinFileresources.canEdit). Null for
 * datasets imported before the creator was recorded: administrators only.
 */
public class CousinDataset extends ViewTableDatasets
{
	private Integer datasetCreatedBy;

	public Integer getDatasetCreatedBy()
	{
		return datasetCreatedBy;
	}

	public void setDatasetCreatedBy(Integer datasetCreatedBy)
	{
		this.datasetCreatedBy = datasetCreatedBy;
	}
}
