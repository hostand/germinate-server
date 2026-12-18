package jhi.germinate.server.util;

import jhi.germinate.server.database.codegen.tables.pojos.Datasets;

/**
 * COUSIN: a dataset added or changed (POST / PATCH dataset) with its embargo days, YYYY-MM-DD or empty (see
 * CousinDatasetEmbargo), which the generated pojo does not know.
 */
public class CousinDatasetInput extends Datasets
{
	private String embargoStart;
	private String embargoEnd;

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
}
