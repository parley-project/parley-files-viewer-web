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

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

import us.bringardner.parley.json.JsonObjectBuilder;
import us.bringardner.parley.json.JsonValue;
import us.bringardner.parley.json.ParleyJson;

/**
 * The user's Favorites: places to go to again, kept by the host's {@link FavoritesStore}. A favorite is a place
 * in one of the host's file systems ({@code root}: its name, and a path) or a connection ({@code scheme}, host,
 * port, user, path, and how the user logs in: {@code auth} is "key" or "keyfile" with the {@code keyPath} of the key
 * file in the user's own files; none for a password). A favorite never holds a secret: connecting asks for the
 * password or the key.
 */
class Favorites {

	static final int MAX = 200;

	private final FavoritesStore store;

	Favorites(FavoritesStore store) {
		this.store = store;
	}

	/** @return the favorites by name (one the store holds that is not a favorite of the viewer is left out) */
	synchronized List<JsonValue> list() throws IOException {
		List<JsonValue> ret = new ArrayList<>();
		for(String text : store.load()) {
			try {
				JsonValue v = ParleyJson.parse(new ByteArrayInputStream(text.getBytes(StandardCharsets.UTF_8)));
				if( !v.get("name").string().isEmpty() ) {
					ret.add(v);
				}
			} catch (RuntimeException e) {
				// (not one of ours: left alone)
			}
		}
		ret.sort((a, b) -> a.get("name").string().compareToIgnoreCase(b.get("name").string()));
		return ret;
	}

	/** Adds a favorite, or replaces the one with its name. */
	synchronized void put(String name, JsonValue place) throws IOException {
		int others = 0;
		for(JsonValue v : list()) {
			if( !name.equals(v.get("name").string()) ) {
				others++;
			}
		}
		if( others >= MAX ) {
			throw new IOException("There are "+MAX+" favorites: remove one first");
		}
		store.save(name, place.toString());
	}

	/** @return true if there was a favorite with that name */
	synchronized boolean remove(String name) throws IOException {
		return store.remove(name);
	}

	/** @return a favorite for a place in one of the host's file systems */
	static JsonValue rootPlace(String name, String root, String path) {
		JsonObjectBuilder o = ParleyJson.object().put("name", name).put("root", root).put("path", path);
		return o.build();
	}

	/**
	 * @param auth    "key" (a key file from the user's computer: it is chosen again), "keyfile" (the {@code keyPath} in the
	 *                user's files), or anything else for a password
	 * @return a favorite for a connection (no secret in it)
	 */
	static JsonValue connectionPlace(String name, String scheme, String host, int port, String user, String path, String auth, String keyPath) {
		JsonObjectBuilder o = ParleyJson.object().put("name", name).put("scheme", scheme).put("host", host).put("port", port);
		if( user != null && !user.isEmpty() ) {
			o.put("user", user);
		}
		if( "key".equals(auth) || "keyfile".equals(auth) ) {
			o.put("auth", auth);
			if( "keyfile".equals(auth) ) {
				o.put("keyPath", keyPath);
			}
		}
		return o.put("path", path).build();
	}
}
