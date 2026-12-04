package jhi.germinate.server.resource.story;

import com.google.gson.Gson;
import com.google.gson.reflect.TypeToken;
import org.jooq.Field;
import org.jooq.impl.DSL;

import java.util.*;

/**
 * COUSIN: the tags of the data stories (column `stories`.`tags`, a JSON array of texts, unknown to the generated
 * classes): trimmed, empty ones and repeats (ignoring case) left out, at most {@link #MAX_TAGS} of at most
 * {@link #MAX_LENGTH} characters each; none: NULL.
 */
public class StoryTags
{
	public static final Field<String> FIELD      = DSL.field(DSL.name("stories", "tags"), String.class);
	public static final int           MAX_TAGS   = 20;
	public static final int           MAX_LENGTH = 50;

	private static final Gson GSON = new Gson();

	/** The tags of a JSON array (as sent by the form or read from the view); not an array: none */
	public static List<String> parse(String json)
	{
		if (json == null || json.trim().isEmpty())
			return null;
		try
		{
			List<String> tags = GSON.fromJson(json, new TypeToken<List<String>>()
			{
			}.getType());
			return normalize(tags);
		}
		catch (Exception e)
		{
			return null;
		}
	}

	public static List<String> normalize(List<String> tags)
	{
		if (tags == null)
			return null;
		List<String> result = new ArrayList<>();
		Set<String> seen = new HashSet<>();
		for (String tag : tags)
		{
			if (tag == null)
				continue;
			String t = tag.trim().replaceAll("\\s+", " ");
			if (t.isEmpty())
				continue;
			if (t.length() > MAX_LENGTH)
				t = t.substring(0, MAX_LENGTH).trim();
			if (seen.add(t.toLowerCase(Locale.ROOT)))
				result.add(t);
			if (result.size() >= MAX_TAGS)
				break;
		}
		return result.isEmpty() ? null : result;
	}

	public static String toJson(List<String> tags)
	{
		return tags == null || tags.isEmpty() ? null : GSON.toJson(tags);
	}
}
