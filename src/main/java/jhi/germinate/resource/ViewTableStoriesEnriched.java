package jhi.germinate.resource;

import jhi.germinate.server.database.codegen.tables.pojos.ViewTableStories;
import lombok.*;

import java.util.List;
import lombok.experimental.Accessors;

@NoArgsConstructor
@Getter
@Setter
@Accessors(chain = true)
public class ViewTableStoriesEnriched extends ViewTableStories
{
	private boolean canAccess = false;
	// COUSIN: the short name of the link of the story (#/story/<slug>), column story_slug of the view (unknown to the
	// generated classes); also read from the body of PATCH story/{id}
	private String  storySlug;
	// COUSIN: the tags of the story (column story_tags of the view, a JSON array of texts); also read from the body of
	// PATCH story/{id}
	private List<String> storyTags;
	// COUSIN: the name of the user who created the story (its full name in Gatekeeper, else its user name)
	private String storyUserName;
}
