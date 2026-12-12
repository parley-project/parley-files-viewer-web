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
import us.bringardner.parley.json.JsonValue;
import us.bringardner.parley.json.ParleyJson;

/** Favorites kept in one file ({@value #FILE_NAME}) of a folder of the user's own settings. */
class FolderFavoritesStore implements FavoritesStore {

	static final String FILE_NAME = "files-viewer-favorites.json";

	private final FileSource folder;

	FolderFavoritesStore(FileSource folder) {
		this.folder = folder;
	}

	private synchronized List<JsonValue> read() throws IOException {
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

	@Override
	public synchronized List<String> load() throws IOException {
		List<String> ret = new ArrayList<>();
		for(JsonValue v : read()) {
			ret.add(v.toString());
		}
		return ret;
	}

	@Override
	public synchronized void save(String name, String place) throws IOException {
		List<JsonValue> keep = without(name);
		keep.add(ParleyJson.parse(new ByteArrayInputStream(place.getBytes(StandardCharsets.UTF_8))));
		write(keep);
	}

	@Override
	public synchronized boolean remove(String name) throws IOException {
		List<JsonValue> all = read();
		List<JsonValue> keep = without(name);
		if( keep.size() == all.size() ) {
			return false;
		}
		write(keep);
		return true;
	}

	private List<JsonValue> without(String name) throws IOException {
		List<JsonValue> keep = new ArrayList<>();
		for(JsonValue v : read()) {
			if( !name.equals(v.get("name").string()) ) {
				keep.add(v);
			}
		}
		return keep;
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
}
