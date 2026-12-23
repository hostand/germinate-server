package jhi.germinate.server.util.importer;

import jhi.germinate.server.Database;
import jhi.germinate.server.database.codegen.tables.records.DatasetsRecord;
import jhi.germinate.server.util.CousinDatasetUpload;
import org.jooq.DSLContext;
import org.jooq.impl.DSL;

import java.io.File;
import java.sql.*;
import java.util.*;

import static jhi.germinate.server.database.codegen.tables.Datasets.DATASETS;
import static jhi.germinate.server.database.codegen.tables.Experiments.EXPERIMENTS;
import static jhi.germinate.server.database.codegen.tables.Mapdefinitions.MAPDEFINITIONS;
import static jhi.germinate.server.database.codegen.tables.Mapfeaturetypes.MAPFEATURETYPES;
import static jhi.germinate.server.database.codegen.tables.Maps.MAPS;
import static jhi.germinate.server.database.codegen.tables.Markers.MARKERS;
import static jhi.germinate.server.database.codegen.tables.Markertypes.MARKERTYPES;

/**
 * COUSIN: the dataset of a genotype upload given on the page (CousinDatasetUpload), shared by the genotype importers of
 * COUSIN (Excel, flat text, HapMap, VCF). Always a NEW dataset (one HDF5 file per dataset: another import into it would
 * replace its data), created before the import of Germinate and given to it. Afterwards the map the import made is named
 * after the dataset, and the experiments it made for nothing (named after the file or its header) are removed. An Excel
 * or flat text file: its new markers (and their map definitions) of the marker type given on the page, the types the
 * import made for nothing (UNKNOWN, that of a header) removed; HapMap and VCF: SNP, as their imports give.
 * A legacy Excel file confirmed on the page (upload.legacy): imported as Germinate does, its new dataset named
 * "<Title> (Legacy)".
 */
final class CousinGenotypeUpload
{
	private CousinGenotypeUpload()
	{
	}

	/** The dataset given with the file (null: none) */
	static CousinDatasetUpload read(File input)
	{
		return input == null ? null : CousinDatasetUpload.read(input.getParentFile());
	}

	static final int MARKER_TYPE_MAX = 255;

	/** What is wrong with the dataset given (empty: fine); legacyAllowed: only for an Excel file; markerType: required */
	static List<String> problems(CousinDatasetUpload upload, boolean legacyAllowed, boolean markerType)
	{
		List<String> result = new ArrayList<>();
		if (upload == null)
		{
			result.add("No dataset given: add a new one on the upload page.");
			return result;
		}
		if (upload.legacy)
		{
			if (!legacyAllowed)
				result.add("Only an Excel file can be of the legacy template.");
			return result;
		}
		if (upload.datasetId != null)
		{
			result.add("Genotypes go into a new dataset only.");
			return result;
		}
		if (markerType && (upload.markerType == null || upload.markerType.trim().isEmpty()))
			result.add("No marker type given.");
		else if (markerType && upload.markerType.trim().length() > MARKER_TYPE_MAX)
			result.add("The marker type is too long.");
		try (Connection conn = Database.getConnection())
		{
			result.addAll(upload.problems(Database.getContext(conn)));
		}
		catch (SQLException e)
		{
			result.add(e.getMessage());
		}
		return result;
	}

	/** The new dataset (its experiment, license, collaborators) in one transaction */
	static DatasetsRecord create(CousinDatasetUpload upload)
		throws SQLException
	{
		try (Connection conn = Database.getConnection())
		{
			DSLContext context = Database.getContext(conn);
			Integer id = context.transactionResult(configuration -> upload.apply(DSL.using(configuration)));
			return context.selectFrom(DATASETS).where(DATASETS.ID.eq(id)).fetchOne();
		}
	}

	/** The highest map, experiment, marker, marker type and map feature type ids before the import of Germinate */
	static int[] mark()
		throws SQLException
	{
		try (Connection conn = Database.getConnection())
		{
			DSLContext context = Database.getContext(conn);
			Integer map = context.select(DSL.max(MAPS.ID)).from(MAPS).fetchOne(0, Integer.class);
			Integer experiment = context.select(DSL.max(EXPERIMENTS.ID)).from(EXPERIMENTS).fetchOne(0, Integer.class);
			Integer marker = context.select(DSL.max(MARKERS.ID)).from(MARKERS).fetchOne(0, Integer.class);
			Integer markerType = context.select(DSL.max(MARKERTYPES.ID)).from(MARKERTYPES).fetchOne(0, Integer.class);
			Integer featureType = context.select(DSL.max(MAPFEATURETYPES.ID)).from(MAPFEATURETYPES).fetchOne(0, Integer.class);
			return new int[]{map == null ? 0 : map, experiment == null ? 0 : experiment, marker == null ? 0 : marker, markerType == null ? 0 : markerType, featureType == null ? 0 : featureType};
		}
	}

	/** After the import: its map named after the dataset, its experiments without a dataset removed; markerType (not null):
	 * the type of its new markers and of the definitions of its map */
	static void finish(int[] before, DatasetsRecord dataset, String markerType)
		throws SQLException
	{
		if (before == null || dataset == null)
			return;
		try (Connection conn = Database.getConnection())
		{
			DSLContext context = Database.getContext(conn);
			String name = dataset.getName();
			context.update(MAPS).set(MAPS.NAME, name).set(MAPS.DESCRIPTION, name).where(MAPS.ID.gt(before[0])).execute();
			context.deleteFrom(EXPERIMENTS)
				   .where(EXPERIMENTS.ID.gt(before[1]))
				   .andNotExists(DSL.selectOne().from(DATASETS).where(DATASETS.EXPERIMENT_ID.eq(EXPERIMENTS.ID)))
				   .execute();

			String type = markerType == null ? null : markerType.trim();
			if (type == null || type.isEmpty())
				return;
			Integer typeId = context.select(MARKERTYPES.ID).from(MARKERTYPES).where(MARKERTYPES.DESCRIPTION.eq(type)).orderBy(MARKERTYPES.ID).limit(1).fetchOne(MARKERTYPES.ID);
			if (typeId == null)
				typeId = context.insertInto(MARKERTYPES, MARKERTYPES.DESCRIPTION).values(type).returning(MARKERTYPES.ID).fetchOne(MARKERTYPES.ID);
			Integer featureId = context.select(MAPFEATURETYPES.ID).from(MAPFEATURETYPES).where(MAPFEATURETYPES.DESCRIPTION.eq(type)).orderBy(MAPFEATURETYPES.ID).limit(1).fetchOne(MAPFEATURETYPES.ID);
			if (featureId == null)
				featureId = context.insertInto(MAPFEATURETYPES, MAPFEATURETYPES.DESCRIPTION).values(type).returning(MAPFEATURETYPES.ID).fetchOne(MAPFEATURETYPES.ID);
			context.update(MARKERS).set(MARKERS.MARKERTYPE_ID, typeId).where(MARKERS.ID.gt(before[2])).execute();
			context.update(MAPDEFINITIONS).set(MAPDEFINITIONS.MAPFEATURETYPE_ID, featureId).where(MAPDEFINITIONS.MAP_ID.gt(before[0])).execute();
			// The types the import made for nothing (UNKNOWN, that of a header)
			context.deleteFrom(MARKERTYPES).where(MARKERTYPES.ID.gt(before[3])).and(MARKERTYPES.ID.ne(typeId))
				   .andNotExists(DSL.selectOne().from(MARKERS).where(MARKERS.MARKERTYPE_ID.eq(MARKERTYPES.ID))).execute();
			context.deleteFrom(MAPFEATURETYPES).where(MAPFEATURETYPES.ID.gt(before[4])).and(MAPFEATURETYPES.ID.ne(featureId))
				   .andNotExists(DSL.selectOne().from(MAPDEFINITIONS).where(MAPDEFINITIONS.MAPFEATURETYPE_ID.eq(MAPFEATURETYPES.ID))).execute();
		}
	}

	/** The highest dataset id now (a legacy import: the dataset it creates is after it) */
	static Integer lastDatasetId()
		throws SQLException
	{
		try (Connection conn = Database.getConnection())
		{
			return Database.getContext(conn).select(DSL.max(DATASETS.ID)).from(DATASETS).fetchOne(0, Integer.class);
		}
	}

	/** A legacy import: the dataset it created (not one it found) named "<Title> (Legacy)" */
	static void nameLegacy(Integer lastId, DatasetsRecord dataset)
		throws SQLException
	{
		if (dataset == null || (lastId != null && dataset.getId() <= lastId))
			return;
		try (Connection conn = Database.getConnection())
		{
			DSLContext context = Database.getContext(conn);
			String name = CousinDatasetUpload.legacyName(context, dataset.getName());
			context.update(DATASETS).set(DATASETS.NAME, name).where(DATASETS.ID.eq(dataset.getId())).execute();
			dataset.setName(name);
		}
	}
}
