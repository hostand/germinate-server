package jhi.germinate.server.util;

import jhi.germinate.server.database.codegen.tables.pojos.ViewTableDatasets;
import org.jooq.*;
import org.jooq.impl.*;

import java.util.*;

import static jhi.germinate.server.database.codegen.tables.ViewTableDatasets.VIEW_TABLE_DATASETS;

/**
 * COUSIN: a row of view_table_datasets with its creator (datasets.created_by), which the generated pojo does not know:
 * the front shows editing and deleting only to the creator and administrators (see CousinFileresources.canEdit). Null for
 * datasets imported before the creator was recorded: administrators only.
 * Its embargo (CousinDatasetEmbargo): the days and the state chosen (datasetState: the state in force).
 */
public class CousinDataset extends ViewTableDatasets
{
	/**
	 * The columns to read from view_table_datasets: those of the generated classes, then those they do not know (by
	 * name: "*" would read the columns by their place, which the new ones change)
	 */
	public static List<SelectFieldOrAsterisk> fields()
	{
		List<SelectFieldOrAsterisk> result = new ArrayList<>(Arrays.asList(VIEW_TABLE_DATASETS.fields()));
		Field<Integer> datasetId = DSL.field(DSL.name(VIEW_TABLE_DATASETS.getName(), "dataset_id"), SQLDataType.INTEGER);
		// Its data resources without its shapefile, which has its own count (map_shapes) and list
		result.remove(VIEW_TABLE_DATASETS.FILERESOURCE_IDS);
		result.add(DSL.field("(SELECT JSON_ARRAYAGG(dfr.`fileresource_id`) FROM `datasetfileresources` dfr JOIN `fileresources` fr ON fr.`id` = dfr.`fileresource_id` JOIN `fileresourcetypes` frt ON frt.`id` = fr.`fileresourcetype_id` WHERE dfr.`dataset_id` = {0} AND frt.`name` <> '" + CousinShapefile.TYPE_NAME + "')", VIEW_TABLE_DATASETS.FILERESOURCE_IDS.getDataType(), datasetId).as(VIEW_TABLE_DATASETS.FILERESOURCE_IDS.getName()));
		result.add(DSL.field(CousinShapefile.COUNT_SQL, SQLDataType.INTEGER, datasetId).as("map_shapes"));
		result.add(DSL.field(DSL.name(VIEW_TABLE_DATASETS.getName(), "dataset_created_by"), SQLDataType.INTEGER).as("dataset_created_by"));
		result.add(DSL.field(DSL.name(VIEW_TABLE_DATASETS.getName(), "dataset_state_stored"), SQLDataType.VARCHAR).as("dataset_state_stored"));
		result.add(DSL.field("DATE_FORMAT({0}, '%Y-%m-%d')", SQLDataType.VARCHAR, DSL.field(DSL.name(VIEW_TABLE_DATASETS.getName(), "embargo_start"))).as("embargo_start"));
		result.add(DSL.field("DATE_FORMAT({0}, '%Y-%m-%d')", SQLDataType.VARCHAR, DSL.field(DSL.name(VIEW_TABLE_DATASETS.getName(), "embargo_end"))).as("embargo_end"));
		// The full name of its Data Submitter (who created it; Data Uploader of before)
		result.add(DSL.field("(SELECT CONCAT_WS(' ', c.`first_name`, c.`last_name`) FROM `datasetcollaborators` dc JOIN `collaborators` c ON c.`id` = dc.`collaborator_id` WHERE dc.`dataset_id` = {0} AND (LOWER(dc.`collaborator_roles`) LIKE '%data submitter%' OR LOWER(dc.`collaborator_roles`) LIKE '%data uploader%') ORDER BY dc.`id` LIMIT 1)", SQLDataType.VARCHAR, DSL.field(DSL.name(VIEW_TABLE_DATASETS.getName(), "dataset_id"))).as("data_submitter"));
		// The number of its map overlays (GeoTIFFs)
		result.add(DSL.field("(SELECT COUNT(1) FROM `mapoverlays` mo WHERE mo.`dataset_id` = {0} AND COALESCE(mo.`is_legend`, 0) = 0)", SQLDataType.INTEGER, DSL.field(DSL.name(VIEW_TABLE_DATASETS.getName(), "dataset_id"))).as("map_overlays"));
		return result;
	}

	private Integer datasetCreatedBy;
	private String  datasetStateStored;
	private String  embargoStart;
	private String  embargoEnd;
	private String  dataSubmitter;
	private Integer mapOverlays;
	private Integer mapShapes;

	public Integer getMapShapes()
	{
		return mapShapes;
	}

	public void setMapShapes(Integer mapShapes)
	{
		this.mapShapes = mapShapes;
	}

	public Integer getMapOverlays()
	{
		return mapOverlays;
	}

	public void setMapOverlays(Integer mapOverlays)
	{
		this.mapOverlays = mapOverlays;
	}

	public String getDataSubmitter()
	{
		return dataSubmitter;
	}

	public void setDataSubmitter(String dataSubmitter)
	{
		this.dataSubmitter = dataSubmitter;
	}

	public String getDatasetStateStored()
	{
		return datasetStateStored;
	}

	public void setDatasetStateStored(String datasetStateStored)
	{
		this.datasetStateStored = datasetStateStored;
	}

	public String getEmbargoStart()
	{
		return embargoStart;
	}

	public void setEmbargoStart(String embargoStart)
	{
		this.embargoStart = embargoStart;
	}

	public String getEmbargoEnd()
	{
		return embargoEnd;
	}

	public void setEmbargoEnd(String embargoEnd)
	{
		this.embargoEnd = embargoEnd;
	}

	public Integer getDatasetCreatedBy()
	{
		return datasetCreatedBy;
	}

	public void setDatasetCreatedBy(Integer datasetCreatedBy)
	{
		this.datasetCreatedBy = datasetCreatedBy;
	}
}
