package jhi.germinate.resource;

import jhi.germinate.server.database.codegen.tables.pojos.ViewTableInstitutionDatasets;
import jhi.germinate.server.util.CousinInstitutionCoordinates;

/**
 * COUSIN: a row of the institution datasets table (institution/dataset/table) with the coordinates of its institution
 * (see CousinInstitutionCoordinates), null when it has none
 */
public class ViewTableInstitutionDatasetsWithCoordinates extends ViewTableInstitutionDatasets implements CousinInstitutionCoordinates.Located
{
	// COUSIN: the datasets of the institution by dataset type (its description: genotype, allelefreq, unknown...), every type
	private java.util.Map<String, java.util.List<Integer>> datasetIdsByType;

	public java.util.Map<String, java.util.List<Integer>> getDatasetIdsByType()
	{
		return datasetIdsByType;
	}

	public void setDatasetIdsByType(java.util.Map<String, java.util.List<Integer>> datasetIdsByType)
	{
		this.datasetIdsByType = datasetIdsByType;
	}

	private Double institutionLatitude;
	private Double institutionLongitude;

	public Double getInstitutionLatitude()
	{
		return institutionLatitude;
	}

	@Override
	public void setInstitutionLatitude(Double institutionLatitude)
	{
		this.institutionLatitude = institutionLatitude;
	}

	public Double getInstitutionLongitude()
	{
		return institutionLongitude;
	}

	@Override
	public void setInstitutionLongitude(Double institutionLongitude)
	{
		this.institutionLongitude = institutionLongitude;
	}
}
