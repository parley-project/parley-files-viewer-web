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

import java.io.IOException;
import java.util.List;

/**
 * Where a user's Favorites are kept: the host decides (a file in a settings folder, a user's attributes in a
 * registry, a database). Each favorite is the text of a JSON object that has a {@code name}; the store keeps the text as
 * it is and keeps one favorite apart from the others, so saving or removing one does not touch the rest. A
 * favorite never holds a secret, and the viewer never connects from one by itself.
 */
public interface FavoritesStore {

	/** @return the saved favorites, each as the text of a JSON object (in any order) */
	List<String> load() throws IOException;

	/**
	 * Saves a favorite, replacing the one with the same name.
	 *
	 * @param name  the favorite's name
	 * @param place the text of its JSON object
	 * @throws IOException if it can't be kept (too long for the store, ...), with a reason the user may be told
	 */
	void save(String name, String place) throws IOException;

	/** @return true if there was a favorite with that name */
	boolean remove(String name) throws IOException;
}
