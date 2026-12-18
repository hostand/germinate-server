package jhi.germinate.resource;

import lombok.*;
import lombok.experimental.Accessors;

/** COUSIN: climates to merge into the preferred one */
@NoArgsConstructor
@Getter
@Setter
@Accessors(chain = true)
public class ClimateUnificationRequest
{
	private Integer   preferredClimateId;
	private Integer[] otherClimateIds;
}
