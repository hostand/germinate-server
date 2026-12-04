package jhi.germinate.server.resource.story;

import org.jooq.*;
import org.jooq.impl.DSL;

import java.util.*;

import static jhi.germinate.server.database.codegen.tables.ImageToTags.IMAGE_TO_TAGS;
import static jhi.germinate.server.database.codegen.tables.Imagetags.IMAGETAGS;

/**
 * COUSIN: the tags of a data story given to its images (its cover, those of its steps): each tag found by its name
 * (case ignored) among the image tags, else created; an image keeps the tags it already has.
 */
public class StoryImageTags
{
	public static void add(DSLContext context, List<Integer> imageIds, List<String> tags)
	{
		if (imageIds == null || imageIds.isEmpty() || tags == null || tags.isEmpty())
			return;

		for (String tag : tags)
		{
			Integer tagId = context.select(IMAGETAGS.ID).from(IMAGETAGS)
								   .where(DSL.lower(IMAGETAGS.TAG_NAME).eq(tag.toLowerCase(Locale.ROOT)))
								   .limit(1)
								   .fetchOne(IMAGETAGS.ID);
			if (tagId == null)
			{
				tagId = context.insertInto(IMAGETAGS, IMAGETAGS.TAG_NAME).values(tag).returning(IMAGETAGS.ID).fetchOne().getId();
			}

			for (Integer imageId : imageIds)
			{
				if (imageId == null)
					continue;
				context.insertInto(IMAGE_TO_TAGS, IMAGE_TO_TAGS.IMAGE_ID, IMAGE_TO_TAGS.IMAGETAG_ID)
					   .values(imageId, tagId)
					   .onDuplicateKeyIgnore()
					   .execute();
			}
		}
	}
}
