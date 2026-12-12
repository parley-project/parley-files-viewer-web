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
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

import us.bringardner.parley.files.FileSource;
import us.bringardner.parley.json.JsonArrayBuilder;
import us.bringardner.parley.json.JsonObjectBuilder;
import us.bringardner.parley.json.JsonValue;
import us.bringardner.parley.json.ParleyJson;

/**
 * The user's Favorites: places to go to again, in a file of the user's own settings folder. A favorite is a place
 * in one of the host's file systems ({@code root}: its name, and a path) or a connection ({@code scheme}, host,
 * port, user and path). A favorite never holds a secret: connecting asks for the password.
 */
final class Favorites {

	static final String FILE_NAME = "files-viewer-favorites.json";
	static final int MAX = 200;

	private final FileSource folder;

	Favorites(FileSource folder) {
		this.folder = folder;
	}

	/** @return the favorites, as the file has them (a list of JSON objects) */
	synchronized List<JsonValue> list() throws IOException {
		FileSource f = folder.getChild(FILE_NAME);
		if( !f.exists() ) {
			return new ArrayList<>();
		}
		byte[] data;
		try (InputStream in = f.getInputStream()) {
			data = in.readNBytes(1024*1024);
		}
		try {
			JsonValue v = ParleyJson.parse(new ByteArrayInputStream(data));
			return new ArrayList<>(v.elements());
		} catch (RuntimeException e) {
			throw new IOException("The favorites file can't be read: it is not the viewer's");
		}
	}

	/** Adds a favorite, or replaces the one with its name. */
	synchronized void put(String name, JsonValue place) throws IOException {
		List<JsonValue> all = list();
		List<JsonValue> keep = new ArrayList<>();
		for(JsonValue v : all) {
			if( !name.equals(v.get("name").string()) ) {
				keep.add(v);
			}
		}
		if( keep.size() >= MAX ) {
			throw new IOException("There are "+MAX+" favorites: remove one first");
		}
		keep.add(place);
		write(keep);
	}

	/** @return true if there was a favorite with that name */
	synchronized boolean remove(String name) throws IOException {
		List<JsonValue> all = list();
		List<JsonValue> keep = new ArrayList<>();
		for(JsonValue v : all) {
			if( !name.equals(v.get("name").string()) ) {
				keep.add(v);
			}
		}
		if( keep.size() == all.size() ) {
			return false;
		}
		write(keep);
		return true;
	}

	private void write(List<JsonValue> items) throws IOException {
		items.sort((a, b) -> a.get("name").string().compareToIgnoreCase(b.get("name").string()));
		JsonArrayBuilder b = ParleyJson.array();
		for(JsonValue v : items) {
			b.add(v);
		}
		byte[] data = b.build().toString().getBytes(StandardCharsets.UTF_8);
		try (OutputStream out = folder.getChild(FILE_NAME).getOutputStream(false)) {
			out.write(data);
		}
	}

	/** @return a favorite for a place in one of the host's file systems */
	static JsonValue rootPlace(String name, String root, String path) {
		JsonObjectBuilder o = ParleyJson.object().put("name", name).put("root", root).put("path", path);
		return o.build();
	}

	/** @return a favorite for a connection (no secret in it) */
	static JsonValue connectionPlace(String name, String scheme, String host, int port, String user, String path) {
		JsonObjectBuilder o = ParleyJson.object().put("name", name).put("scheme", scheme).put("host", host).put("port", port);
		if( user != null && !user.isEmpty() ) {
			o.put("user", user);
		}
		return o.put("path", path).build();
	}
}
