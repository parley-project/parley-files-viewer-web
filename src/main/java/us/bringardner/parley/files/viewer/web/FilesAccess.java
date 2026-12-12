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

import java.util.List;

import us.bringardner.parley.files.FileSource;

/**
 * What the host says about the user who made a request: who it is, the token that protects the changes it makes,
 * and what the user may reach. The host answers from its own login session, so the viewer has no login of its own.
 */
public interface FilesAccess {

	/** @return the user's name, shown in the page */
	String getUser();

	/**
	 * @return the session's CSRF token: a request that changes anything must send it in the header
	 *         {@code X-Files-Csrf}. It must be unguessable and the same for the whole login session.
	 */
	String getCsrfToken();

	/** @return the file systems the user sees, in the order shown; the first is opened first */
	List<FileRoot> getRoots();

	/**
	 * @return how this user may connect to other file systems (ftp, sftp, webdav ...), or null when the user may
	 *         not: the Connect command is then not in the page. Off by default.
	 */
	default ConnectPolicy getConnectPolicy() {
		return null;
	}

	/**
	 * @return a folder of the user's own where the viewer keeps its Favorites (a file in it), or null for none
	 *         (the Favorites menu is then not in the page); it should be a folder only this user can reach
	 */
	default FileSource getSettingsFolder() {
		return null;
	}

	/**
	 * @return where the user's Favorites are kept, or null for none (the Favorites menu is then not in the page).
	 *         By default a file in {@link #getSettingsFolder()}; a host may keep them anywhere else (a user's
	 *         attributes in a registry, say), so that they go when the user does
	 */
	default FavoritesStore getFavoritesStore() {
		FileSource folder = getSettingsFolder();
		return folder == null ? null : new FolderFavoritesStore(folder);
	}
}
