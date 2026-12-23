package jhi.germinate.server.util.importer;

import jhi.germinate.server.database.pojo.ImportStatus;
import jhi.germinate.server.util.StringUtils;
import jhi.germinate.server.util.importer.task.FlatFileTransposeTask;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.*;
import java.util.zip.GZIPInputStream;

/**
 * COUSIN: a VCF file imported as the genotype templates are (GenotypeFlatFileImporter, unchanged): only what they store
 * is read. The VCF is turned into the flat file of Germinate, then imported by it (markers, map, dataset members, HDF5):
 * <ul>
 * <li>a marker per data line: its ID, or CHROM_POS when the ID is "."; its chromosome (CHROM) and position (POS);</li>
 * <li>a germplasm per sample column (after FORMAT), by its name, as in the templates;</li>
 * <li>a call from GT only: the alleles of REF and ALT; homozygous one allele (A), heterozygous joined by "/" (A/G),
 * any missing allele (./.) an empty call. QUAL, FILTER, INFO and the other FORMAT fields are not read.</li>
 * </ul>
 * Also gzipped (.vcf.gz). The dataset is the new one given on the upload page (CousinGenotypeFlatFileImporter), the map
 * named after it; the marker type SNP (as the HapMap import). The file kept with the dataset is the VCF.
 */
public class CousinVcfGenotypeImporter extends CousinGenotypeFlatFileImporter
{
	private static final int FIRST_SAMPLE = 9;

	private File    vcf;
	private boolean converted;

	public CousinVcfGenotypeImporter(Integer importJobId)
	{
		super(importJobId);
	}

	@Override
	protected void prepare()
	{
		super.prepare();
		if (vcf == null)
			vcf = getInputFile();
		converted = convert();
		if (converted)
			setInputFile(new File(vcf.getParentFile(), vcf.getName() + ".txt"));
	}

	@Override
	protected void checkFile(BufferedReader br)
	{
		// A VCF that could not be read: its errors only
		if (converted)
			super.checkFile(br);
	}

	@Override
	protected void postImport()
	{
		// The VCF kept with the dataset, not the flat file made of it
		File flat = getInputFile();
		setInputFile(vcf);
		super.postImport();
		setInputFile(flat);
	}

	@Override
	protected boolean withMarkerType()
	{
		return false;
	}

	/** The VCF as a flat file with a marker per row, transposed into the flat file of Germinate (a germplasm per row) */
	private boolean convert()
	{
		File rows = new File(vcf.getParentFile(), vcf.getName() + ".markers.txt");
		File flat = new File(vcf.getParentFile(), vcf.getName() + ".txt");
		boolean ok = true;
		boolean header = false;
		int markers = 0;
		int columns = 0;

		try (BufferedReader br = reader(vcf);
			 BufferedWriter bw = Files.newBufferedWriter(rows.toPath(), StandardCharsets.UTF_8))
		{
			String line;
			int lineNumber = 0;
			while ((line = br.readLine()) != null)
			{
				lineNumber++;
				if (line.startsWith("##") || line.trim().isEmpty())
					continue;

				String[] parts = line.split("\t", -1);
				if (line.startsWith("#CHROM"))
				{
					if (parts.length <= FIRST_SAMPLE)
					{
						addImportResult(ImportStatus.GENERIC_MISSING_COLUMN, lineNumber, "No sample columns after FORMAT.");
						return false;
					}
					header = true;
					columns = parts.length;
					// The chromosome, position and name of the markers, then the samples (the germplasm)
					List<String> head = new ArrayList<>(List.of("Linkage Group / Chromosome", "Position", "Lines/Markers"));
					head.addAll(Arrays.asList(parts).subList(FIRST_SAMPLE, parts.length));
					bw.write(String.join("\t", head));
					bw.newLine();
					continue;
				}
				if (!header)
				{
					addImportResult(ImportStatus.GENERIC_MISSING_COLUMN, lineNumber, "The #CHROM header line is missing.");
					return false;
				}
				if (parts.length != columns)
				{
					addImportResult(ImportStatus.GENOTYPE_HAPMAP_INCORRECT_ROW_LENGTH, lineNumber, "Not as many columns as the #CHROM line.");
					ok = false;
					continue;
				}

				String chromosome = parts[0].trim();
				String position = parts[1].trim();
				String id = parts[2].trim();
				String name = StringUtils.isEmpty(id) || ".".equals(id) ? chromosome + "_" + position : id;
				try
				{
					Long.parseLong(position);
				}
				catch (NumberFormatException e)
				{
					addImportResult(ImportStatus.GENERIC_INVALID_NUMBER, lineNumber, "POS is not a number: " + position);
					ok = false;
					continue;
				}

				List<String> alleles = new ArrayList<>();
				alleles.add(parts[3].trim());
				String alt = parts[4].trim();
				if (!".".equals(alt) && !alt.isEmpty())
					alleles.addAll(Arrays.asList(alt.split(",")));

				int gt = Arrays.asList(parts[8].trim().split(":")).indexOf("GT");
				if (gt == -1)
				{
					addImportResult(ImportStatus.GENERIC_MISSING_REQUIRED_VALUE, lineNumber, "No GT in FORMAT: " + name);
					ok = false;
					continue;
				}

				List<String> row = new ArrayList<>(List.of(chromosome, position, name));
				for (int c = FIRST_SAMPLE; c < parts.length; c++)
				{
					String[] fields = parts[c].split(":", -1);
					String call = call(gt < fields.length ? fields[gt] : ".", alleles);
					if (call == null)
					{
						addImportResult(ImportStatus.GENERIC_INVALID_MARKER, lineNumber, "GT not of REF and ALT: " + name + " " + parts[c]);
						ok = false;
						call = "";
					}
					row.add(call);
				}
				bw.write(String.join("\t", row));
				bw.newLine();
				markers++;
			}
		}
		catch (IOException e)
		{
			addImportResult(ImportStatus.GENERIC_IO_ERROR, -1, e.getMessage());
			return false;
		}

		if (!header)
		{
			addImportResult(ImportStatus.GENERIC_MISSING_COLUMN, -1, "The #CHROM header line is missing.");
			return false;
		}
		if (markers == 0)
		{
			addImportResult(ImportStatus.GENOTYPE_MISSING_ROW, -1, "No markers in the file.");
			return false;
		}
		if (!ok)
			return false;

		// The header of the flat file: the names of the dataset and map, the marker type
		String name = jobDetails.getOriginalFilename();
		if (name == null)
			name = vcf.getName();
		if (name.toLowerCase(Locale.ROOT).endsWith(".vcf.gz"))
			name = name.substring(0, name.length() - 7);
		else if (name.toLowerCase(Locale.ROOT).endsWith(".vcf"))
			name = name.substring(0, name.length() - 4);
		List<String> prefix = List.of("# fjFile = GENOTYPE", "# dataset = " + name, "# map = " + name, "# markerType = SNP");
		new FlatFileTransposeTask(rows, flat, prefix).run();
		rows.delete();
		if (!flat.exists() || flat.length() == 0)
		{
			addImportResult(ImportStatus.GENERIC_IO_ERROR, -1, "The VCF could not be turned into a genotype file.");
			return false;
		}
		return true;
	}

	/** The lines of the VCF: gzip (.vcf.gz, known by its first bytes) read through GZIP */
	private static BufferedReader reader(File file)
		throws IOException
	{
		boolean gzip;
		try (InputStream in = new FileInputStream(file))
		{
			gzip = in.read() == 0x1f && in.read() == 0x8b;
		}
		InputStream in = new FileInputStream(file);
		if (gzip)
			in = new GZIPInputStream(in, 65536);
		return new BufferedReader(new InputStreamReader(in, StandardCharsets.UTF_8), 65536);
	}

	/** The call of a GT ("0/1", "1|1", "./.", "0"): the alleles, one when all the same, else joined by "/"; null: an index not of REF/ALT */
	private static String call(String gt, List<String> alleles)
	{
		String[] indexes = gt.trim().split("[/|]");
		List<String> result = new ArrayList<>();
		for (String index : indexes)
		{
			if (index.isEmpty() || ".".equals(index))
				return "";
			int i;
			try
			{
				i = Integer.parseInt(index);
			}
			catch (NumberFormatException e)
			{
				return null;
			}
			if (i < 0 || i >= alleles.size())
				return null;
			result.add(alleles.get(i));
		}
		if (result.isEmpty())
			return "";
		return new HashSet<>(result).size() == 1 ? result.get(0) : String.join("/", result);
	}
}
