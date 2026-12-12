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

import us.bringardner.parley.files.FileSource;

/** One file system in a login session: one of the host's {@link FileRoot}s, or a connection the user made. */
final class Volume {

	final String id;
	final String name;
	final FileSource root;
	final boolean readOnly;
	final FileConnection connection;

	Volume(String id, String name, FileSource root, boolean readOnly, FileConnection connection) {
		this.id = id;
		this.name = name;
		this.root = root;
		this.readOnly = readOnly;
		this.connection = connection;
	}

	boolean isRemote() {
		return connection != null;
	}
}
