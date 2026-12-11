package jhi.germinate.server.util;

import javax.imageio.ImageIO;
import javax.imageio.stream.ImageInputStream;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import java.util.regex.Pattern;

/**
 * COUSIN: the rules of image files, the same for the upload of an image (ImageUploadResource) and for the import of
 * images (CousinImageImporter): an image the server can read (its thumbnails, its EXIF data: JPEG, PNG, GIF, BMP; not
 * WebP); a group has one image, its icon: an SVG without code, a JPEG or a PNG.
 */
public class CousinImageFiles
{
	public static final List<String> GROUP_EXTENSIONS = Arrays.asList("svg", "jpg", "jpeg", "jpe", "jfif", "png");

	private static final Pattern EVENT_HANDLER = Pattern.compile("\\son[a-z]+\\s*=");

	public static String getExtension(String filename)
	{
		if (filename == null || !filename.contains("."))
			return "";
		return filename.substring(filename.lastIndexOf('.') + 1).toLowerCase(Locale.ROOT);
	}

	/**
	 * Whether the server can read the image: a JPEG, PNG, GIF or BMP by its content (its first bytes, whatever its
	 * extension: .jpg, .jpeg, .JPG, .jpe, .jfif...); otherwise whether the image reader of Java has a reader for it (read
	 * from a temporary copy: a file in a .zip has no file of its own). A WebP named .png is refused.
	 */
	public static boolean isReadableImage(Path file)
	{
		byte[] head = new byte[12];
		int read;
		try (InputStream is = Files.newInputStream(file))
		{
			read = is.readNBytes(head, 0, head.length);
		}
		catch (IOException e)
		{
			e.printStackTrace();
			return false;
		}

		if (read >= 3 && (head[0] & 0xFF) == 0xFF && (head[1] & 0xFF) == 0xD8 && (head[2] & 0xFF) == 0xFF)
			return true; // JPEG
		if (read >= 8 && (head[0] & 0xFF) == 0x89 && head[1] == 'P' && head[2] == 'N' && head[3] == 'G')
			return true; // PNG
		if (read >= 6 && head[0] == 'G' && head[1] == 'I' && head[2] == 'F' && head[3] == '8')
			return true; // GIF
		if (read >= 2 && head[0] == 'B' && head[1] == 'M')
			return true; // BMP
		if (read >= 12 && head[0] == 'R' && head[1] == 'I' && head[2] == 'F' && head[3] == 'F' && head[8] == 'W' && head[9] == 'E' && head[10] == 'B' && head[11] == 'P')
			return false; // WebP: not read by the server

		File copy = null;
		try
		{
			copy = File.createTempFile("image-check", ".tmp");
			Files.copy(file, copy.toPath(), StandardCopyOption.REPLACE_EXISTING);
			try (ImageInputStream stream = ImageIO.createImageInputStream(copy))
			{
				return stream != null && ImageIO.getImageReaders(stream).hasNext();
			}
		}
		catch (IOException e)
		{
			e.printStackTrace();
			return false;
		}
		finally
		{
			if (copy != null)
				copy.delete();
		}
	}

	/**
	 * The real format of a file the server cannot read, by its first bytes (e.g. an AVIF image named .jpg): WebP, AVIF,
	 * HEIC, TIFF; null when unknown
	 */
	public static String getUnsupportedFormat(Path file)
	{
		byte[] head = new byte[12];
		int read;
		try (InputStream is = Files.newInputStream(file))
		{
			read = is.readNBytes(head, 0, head.length);
		}
		catch (IOException e)
		{
			return null;
		}
		if (read < 12)
			return null;
		String ascii = new String(head, java.nio.charset.StandardCharsets.ISO_8859_1);
		if (ascii.startsWith("RIFF") && ascii.startsWith("WEBP", 8))
			return "WebP";
		if (ascii.startsWith("ftyp", 4))
		{
			String brand = ascii.substring(8, 12).toLowerCase(Locale.ROOT);
			if (brand.startsWith("avif") || brand.startsWith("avis"))
				return "AVIF";
			if (brand.startsWith("hei") || brand.startsWith("hev") || brand.startsWith("mif1") || brand.startsWith("msf1"))
				return "HEIC";
		}
		if (ascii.startsWith("II*") || ascii.startsWith("MM"))
			return "TIFF";
		return null;
	}

	public static boolean isReadableImage(File file)
	{
		return isReadableImage(file.toPath());
	}

	/**
	 * Whether the file is an SVG without code: no script, event handler (on...=), javascript: link or embedded HTML
	 * (foreignObject); at most 1 MB
	 */
	public static boolean isSafeSvg(Path file)
	{
		try
		{
			if (Files.size(file) > 1024 * 1024)
				return false;
			String content = new String(Files.readAllBytes(file), StandardCharsets.UTF_8).toLowerCase(Locale.ROOT);
			if (!content.contains("<svg"))
				return false;
			return !content.contains("<script")
				&& !content.contains("<foreignobject")
				&& !content.contains("javascript:")
				&& !EVENT_HANDLER.matcher(content).find();
		}
		catch (IOException e)
		{
			return false;
		}
	}

	public static boolean isSafeSvg(File file)
	{
		return isSafeSvg(file.toPath());
	}

	/**
	 * Whether the file can be the image of a group: an SVG without code, a JPEG or a PNG the server can read
	 */
	public static boolean isValidGroupImage(Path file, String filename)
	{
		String extension = getExtension(filename);
		if (!GROUP_EXTENSIONS.contains(extension))
			return false;
		return Objects.equals(extension, "svg") ? isSafeSvg(file) : isReadableImage(file);
	}
}
