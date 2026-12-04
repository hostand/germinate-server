package jhi.germinate.resource;

import jhi.germinate.server.database.codegen.tables.pojos.ViewTableGroups;
import lombok.*;
import lombok.experimental.Accessors;

@NoArgsConstructor
@Getter
@Setter
@Accessors(chain = true)
public class ViewTableGroupsEnriched extends ViewTableGroups
{
	// COUSIN: a reference group (column group_is_reference of the view, unknown to the generated classes): only these
	// can be featured on the home page
	private Boolean groupIsReference;
}
