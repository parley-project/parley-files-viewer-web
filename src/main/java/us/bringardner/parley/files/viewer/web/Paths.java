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

import us.bringardner.parley.files.FileSource;

/**
 * The paths a browser sends. A path is {@code /a/b}, below the top of a {@link FileRoot}; it is resolved one name at
 * a time with {@link FileSource#getChild(String)}, so nothing in it can lead out: {@code ..}, {@code .}, an empty
 * name or a name with a separator or a control character is refused, whatever file system is behind it.
 */
final class Paths {

	static final int MAX_NAME = 255;

	private Paths() {
	}

	/** @return the file or folder at path below root (it need not exist) */
	static FileSource resolve(FileSource root, String path) throws IOException {
		FileSource ret = root;
		for(String name : split(path)) {
			ret = ret.getChild(name);
		}
		return ret;
	}

	/** @return the names of path, checked */
	static String[] split(String path) throws IOException {
		if( path == null || path.isEmpty() ) {
			return new String[0];
		}
		String[] parts = path.split("/");
		int n = 0;
		String[] ret = new String[parts.length];
		for(String p : parts) {
			if( p.isEmpty() ) {
				continue;
			}
			checkName(p);
			ret[n++] = p;
		}
		return java.util.Arrays.copyOf(ret, n);
	}

	/** @return path as "/a/b": the root is "/" */
	static String clean(String path) throws IOException {
		String[] names = split(path);
		if( names.length == 0 ) {
			return "/";
		}
		return "/"+String.join("/", names);
	}

	/** @return the name of a file or folder, or an IOException saying why it can't be one */
	static String checkName(String name) throws IOException {
		if( name == null || name.isEmpty() ) {
			throw new IOException("A name is needed");
		}
		if( name.equals(".") || name.equals("..") ) {
			throw new IOException("\""+name+"\" is not a name");
		}
		if( name.length() > MAX_NAME ) {
			throw new IOException("The name is longer than "+MAX_NAME+" characters");
		}
		for(int i = 0; i < name.length(); i++) {
			char c = name.charAt(i);
			if( c == '/' || c == '\\' || c < 0x20 || c == 0x7f ) {
				throw new IOException("A name can't hold \"/\", \"\\\" or a control character");
			}
		}
		return name;
	}

	/** @return folder + "/" + name, folder being "/" or "/a/b" */
	static String join(String folder, String name) {
		return folder.equals("/") ? "/"+name : folder+"/"+name;
	}

	/** @return the folder path of path ("/" for "/a"), or "/" for "/" */
	static String parent(String path) {
		int i = path.lastIndexOf('/');
		return i <= 0 ? "/" : path.substring(0, i);
	}

	/** @return true if path is folder or something below it */
	static boolean isSameOrBelow(String folder, String path) {
		return path.equals(folder) || folder.equals("/") || path.startsWith(folder+"/");
	}
}
