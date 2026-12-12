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

/**
 * A file system a user sees in the viewer, under a name: the top of the folder the host gives that user (for
 * example the user's folder in the FTP area, a {@code ConfinedFileSource}). The viewer never leaves it:
 * every path a browser sends is resolved below {@link #getRoot()} one name at a time.
 */
public final class FileRoot {

	private final String name;
	private final FileSource root;
	private final boolean readOnly;

	public FileRoot(String name, FileSource root, boolean readOnly) {
		this.name = Objects.requireNonNull(name, "name");
		this.root = Objects.requireNonNull(root, "root");
		this.readOnly = readOnly;
	}

	/** @return the name shown for it in the page */
	public String getName() {
		return name;
	}

	/** @return the top of the file system; its children are what the user sees at "/" */
	public FileSource getRoot() {
		return root;
	}

	/** @return true if the viewer must not change anything in it */
	public boolean isReadOnly() {
		return readOnly;
	}
}
