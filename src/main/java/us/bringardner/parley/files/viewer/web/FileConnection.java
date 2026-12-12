/**
 * <PRE>
 * 
 * Copyright Tony Bringarder 1998, 2026 <A href="http://bringardner.com/tony">Tony Bringardner</A>
 * 
 *
 *   Licensed under the Apache License, Version 2.0 (the "License");
 *   you may not use this file except in compliance with the License.
 *   You may obtain a copy of the License at
 *
 *       <A href="http://www.apache.org/licenses/LICENSE-2.0">http://www.apache.org/licenses/LICENSE-2.0</A>
 *
 *   Unless required by applicable law or agreed to in writing, software
 *   distributed under the License is distributed on an "AS IS" BASIS,
 *   WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 *   See the License for the specific language governing permissions and
 *   limitations under the License.
 *  </PRE>
 *   
 *	@author Tony Bringardner   
 */
package us.bringardner.parley.files.viewer.web;

import java.util.Objects;

import us.bringardner.parley.files.FileSource;

/** A connection a user made to another file system: its top, and what to do when it is closed. */
public class FileConnection {

	private final FileSource root;
	private final Runnable closer;

	/**
	 * @param root   where the connection starts (the folder the user asked for, else the file system's top)
	 * @param closer ends the connection (may be null)
	 */
	public FileConnection(FileSource root, Runnable closer) {
		this.root = Objects.requireNonNull(root, "root");
		this.closer = closer;
	}

	public FileSource getRoot() {
		return root;
	}

	/** ends the connection (the host's closer runs; it is safe to call more than once if the closer is) */
	public void close() {
		if( closer != null ) {
			try {
				closer.run();
			} catch (RuntimeException e) {
				// (the connection is gone either way)
			}
		}
	}
}
