package jhi.germinate.resource;

import lombok.*;
import lombok.experimental.Accessors;

import java.util.List;

/**
 * COUSIN: the answer of GET backup: the backups and the storage of the server (its disk and the space of the folders of
 * the data directory of Germinate). Sizes in bytes; a folder that does not exist has the size 0.
 */
@NoArgsConstructor
@Getter
@Setter
@Accessors(chain = true)
public class BackupOverview
{
	private List<BackupResult> backups;
	private Storage            storage;

	@NoArgsConstructor
	@Getter
	@Setter
	@Accessors(chain = true)
	public static class Storage
	{
		// The disk (file system) of the data directory: its size, its free space and the space Germinate can use
		private long diskTotal;
		private long diskFree;
		private long diskUsable;
		// The folders of the data directory: backups, images (configuration images), data (file resources) and async
		private long backups;
		private long images;
		private long fileresources;
		private long async;
		// The temporary folder of this Germinate (in the container, not in the data directory)
		private long temp;
	}
}
