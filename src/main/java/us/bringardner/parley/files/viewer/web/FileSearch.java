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
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;

import us.bringardner.parley.files.FileSource;

/**
 * A search below a folder: by name (with * and ? ), type, size, date and the text a file holds, as the Swing viewer's
 * Search window does. It stops at a limit of results or of time, and says so.
 */
final class FileSearch {

	/** how a number or a date is compared */
	enum Operator {
		NONE, LESS_THAN, EQUAL, GREATER_THAN, BETWEEN;

		static Operator of(String text) {
			if( text == null || text.isEmpty() ) {
				return NONE;
			}
			return valueOf(text.toUpperCase(Locale.ROOT));
		}
	}

	/** a file a search found */
	static final class Hit {
		final String path;
		final FileSource file;

		Hit(String path, FileSource file) {
			this.path = path;
			this.file = file;
		}
	}

	static final int MAX_DEPTH = 40;
	/** a file bigger than this is not read for its text */
	static final long MAX_CONTENT_BYTES = 8L*1024*1024;

	/** the name to match: * and ? stand for anything, and a name with neither matches if it holds the text */
	String name = "";
	boolean caseSensitive;
	/** "file", "folder", "link" or "" for any */
	String type = "";
	Operator sizeOp = Operator.NONE;
	long size1, size2;
	Operator dateOp = Operator.NONE;
	long date1, date2;
	/** text the file must hold (case as caseSensitive says); "" for none */
	String content = "";
	int limit = 500;
	long deadline;

	final List<Hit> hits = new ArrayList<>();
	boolean truncated;
	boolean timedOut;
	int scanned;

	private Pattern namePattern;

	/** Searches below folder (whose path is folderPath). */
	void run(FileSource folder, String folderPath) throws IOException {
		namePattern = compile(name);
		walk(folder, folderPath, 0);
	}

	private boolean walk(FileSource folder, String path, int depth) throws IOException {
		FileSource[] kids;
		try {
			kids = folder.listFiles();
		} catch (IOException e) {
			// (a folder that can't be read is not a reason to stop the search)
			return true;
		}
		if( kids == null ) {
			return true;
		}
		for(FileSource k : kids) {
			if( k == null ) {
				continue;
			}
			if( System.currentTimeMillis() > deadline ) {
				timedOut = true;
				return false;
			}
			scanned++;
			String kidPath = Paths.join(path, k.getName());
			if( matches(k) ) {
				if( hits.size() >= limit ) {
					truncated = true;
					return false;
				}
				hits.add(new Hit(kidPath, k));
			}
			if( FileOperations.isFolder(k) && !FileOperations.isLink(k) && depth < MAX_DEPTH && !walk(k, kidPath, depth+1) ) {
				return false;
			}
		}
		return true;
	}

	private boolean matches(FileSource f) throws IOException {
		boolean folder = FileOperations.isFolder(f);
		boolean link = FileOperations.isLink(f);
		switch( type ) {
		case "file":
			if( folder || link ) {
				return false;
			}
			break;
		case "folder":
			if( !folder || link ) {
				return false;
			}
			break;
		case "link":
			if( !link ) {
				return false;
			}
			break;
		default:
			break;
		}
		if( namePattern != null && !namePattern.matcher(f.getName()).find() ) {
			return false;
		}
		if( sizeOp != Operator.NONE && (folder || !compare(f.length(), sizeOp, size1, size2)) ) {
			return false;
		}
		if( dateOp != Operator.NONE && !compare(f.lastModified(), dateOp, date1, date2) ) {
			return false;
		}
		if( !content.isEmpty() ) {
			return !folder && holds(f);
		}
		return true;
	}

	private static boolean compare(long value, Operator op, long a, long b) {
		switch( op ) {
		case LESS_THAN:
			return value < a;
		case EQUAL:
			return value == a;
		case GREATER_THAN:
			return value > a;
		case BETWEEN:
			return value >= Math.min(a, b) && value <= Math.max(a, b);
		default:
			return true;
		}
	}

	/** @return the pattern for a name with * and ? in it, or one that finds the text anywhere in the name; null for no name */
	private Pattern compile(String text) {
		if( text == null || text.isEmpty() ) {
			return null;
		}
		int flags = caseSensitive ? 0 : Pattern.CASE_INSENSITIVE|Pattern.UNICODE_CASE;
		if( text.indexOf('*') < 0 && text.indexOf('?') < 0 ) {
			return Pattern.compile(Pattern.quote(text), flags);
		}
		StringBuilder b = new StringBuilder("^");
		for(char c : text.toCharArray()) {
			if( c == '*' ) {
				b.append(".*");
			} else if( c == '?' ) {
				b.append('.');
			} else {
				b.append(Pattern.quote(String.valueOf(c)));
			}
		}
		return Pattern.compile(b.append('$').toString(), flags);
	}

	/** @return true if the file (not too big, and text, not binary) holds the content text */
	private boolean holds(FileSource f) throws IOException {
		if( !f.isFile() || f.length() > MAX_CONTENT_BYTES ) {
			return false;
		}
		String needle = caseSensitive ? content : content.toLowerCase(Locale.ROOT);
		byte[] b = new byte[(int) Math.min(f.length(), MAX_CONTENT_BYTES)];
		int got = 0;
		try (InputStream in = f.getInputStream()) {
			while( got < b.length ) {
				int n = in.read(b, got, b.length-got);
				if( n < 0 ) {
					break;
				}
				got += n;
			}
		} catch (IOException e) {
			return false;
		}
		for(int i = 0; i < Math.min(got, 1024); i++) {
			if( b[i] == 0 ) {
				return false;
			}
		}
		String text = new String(b, 0, got, StandardCharsets.UTF_8);
		return (caseSensitive ? text : text.toLowerCase(Locale.ROOT)).contains(needle);
	}
}
