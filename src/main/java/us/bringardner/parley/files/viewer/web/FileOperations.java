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
import java.io.OutputStream;
import java.nio.ByteBuffer;
import java.nio.CharBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import us.bringardner.parley.files.FileSource;
import us.bringardner.parley.files.FileSourceCopy;
import us.bringardner.parley.files.archive.FileSourceSources;
import us.bringardner.parley.files.archive.format.ArchiveEntry;
import us.bringardner.parley.files.archive.format.ArchiveFormat;
import us.bringardner.parley.files.archive.format.ArchiveFormats;
import us.bringardner.parley.files.archive.format.ArchiveReader;
import us.bringardner.parley.files.archive.format.SeekableSource;

/**
 * What the viewer does to files, on {@link FileSource}s and nothing else (no servlet, no JSON), as the Swing viewer does
 * it. The servlet resolves the browser's paths and answers; the work is here.
 */
final class FileOperations {

	/** what to do when something is already where a copy or move puts it */
	enum Conflict {
		/** change nothing and report the names in the way */
		FAIL,
		/** write over it (a folder is merged into a folder) */
		REPLACE,
		/** leave it, and don't copy that one */
		SKIP,
		/** put the new one beside it, as "name 2" */
		RENAME;

		static Conflict of(String text) {
			if( text == null || text.isEmpty() ) {
				return FAIL;
			}
			return valueOf(text.toUpperCase(Locale.ROOT));
		}
	}

	/** what a copy or move did */
	static final class Result {
		int done;
		int skipped;
		final List<String> conflicts = new ArrayList<>();
	}

	private FileOperations() {
	}

	// ---------------------------------------------------------------- listing

	/** @return the folder's children, folders first, then by name */
	static List<FileSource> list(FileSource folder) throws IOException {
		FileSource[] kids = folder.listFiles();
		List<FileSource> ret = new ArrayList<>();
		if( kids != null ) {
			for(FileSource k : kids) {
				if( k != null ) {
					ret.add(k);
				}
			}
		}
		Comparator<FileSource> byName = Comparator.comparing(f -> f.getName().toLowerCase(Locale.ROOT));
		ret.sort(Comparator.comparing((FileSource f) -> !isFolder(f)).thenComparing(byName));
		return ret;
	}

	/** @return true if f is a folder (a link to one is not: it is shown as a link and never walked into) */
	static boolean isFolder(FileSource f) {
		try {
			return f.isDirectory();
		} catch (IOException e) {
			return false;
		}
	}

	static boolean isLink(FileSource f) {
		try {
			return f.getLinkedTo() != null;
		} catch (IOException e) {
			return false;
		}
	}

	static boolean isArchive(FileSource f) {
		return !isFolder(f) && ArchiveFormats.forFileName(f.getName()) != null;
	}

	// ---------------------------------------------------------------- names

	/** @return base+ext if nothing in folder has that name, else "base 2"+ext, "base 3"+ext ... */
	static String unique(FileSource folder, String base, String ext) throws IOException {
		String name = base+ext;
		for(int n = 2; folder.getChild(name).exists(); n++) {
			name = base+" "+n+ext;
		}
		return name;
	}

	/** "report.pdf" is {"report", ".pdf"}; "README" and ".profile" have no extension. */
	static String[] splitExtension(String name) {
		int dot = name.lastIndexOf('.');
		return dot > 0 ? new String[] {name.substring(0, dot), name.substring(dot)} : new String[] {name, ""};
	}

	// ---------------------------------------------------------------- creating and renaming

	static void mkdir(FileSource folder, String name) throws IOException {
		FileSource f = folder.getChild(Paths.checkName(name));
		if( f.exists() ) {
			throw new IOException(name+" already exists");
		}
		if( !f.mkdir() ) {
			throw new IOException("Could not make the folder "+name);
		}
	}

	static void newFile(FileSource folder, String name) throws IOException {
		FileSource f = folder.getChild(Paths.checkName(name));
		if( f.exists() ) {
			throw new IOException(name+" already exists");
		}
		if( !f.createNewFile() ) {
			throw new IOException("Could not make the file "+name);
		}
	}

	static void rename(FileSource folder, String from, String to) throws IOException {
		FileSource src = folder.getChild(Paths.checkName(from));
		FileSource dest = folder.getChild(Paths.checkName(to));
		if( !src.exists() ) {
			throw new IOException(from+" is not there");
		}
		if( dest.exists() ) {
			throw new IOException(to+" already exists");
		}
		if( !src.renameTo(dest) ) {
			throw new IOException("Could not rename "+from+" to "+to);
		}
	}

	// ---------------------------------------------------------------- delete

	/** @return how many files and folders were deleted: a folder, with everything in it; a link is deleted, not followed */
	static int delete(FileSource f) throws IOException {
		int count = 0;
		if( isFolder(f) && !isLink(f) ) {
			FileSource[] kids = f.listFiles();
			if( kids != null ) {
				for(FileSource k : kids) {
					count += delete(k);
				}
			}
		}
		if( !f.delete() ) {
			throw new IOException("Could not delete "+f.getName());
		}
		return count+1;
	}

	// ---------------------------------------------------------------- copy and move

	/**
	 * Copies the named children of from into to. With {@link Conflict#FAIL} nothing is copied when any name is in
	 * the way: the result lists them.
	 */
	static Result copy(FileSource from, List<String> names, FileSource to, Conflict mode) throws IOException {
		return transfer(from, names, to, mode, false);
	}

	/** As {@link #copy}, and what was copied is deleted from where it was (renamed, if it is the same file system). */
	static Result move(FileSource from, List<String> names, FileSource to, Conflict mode) throws IOException {
		return transfer(from, names, to, mode, true);
	}

	private static Result transfer(FileSource from, List<String> names, FileSource to, Conflict mode, boolean move) throws IOException {
		Result ret = new Result();
		if( !to.exists() || !isFolder(to) ) {
			throw new IOException("The folder to put them in is not there");
		}
		if( mode == Conflict.FAIL ) {
			for(String name : names) {
				if( to.getChild(Paths.checkName(name)).exists() ) {
					ret.conflicts.add(name);
				}
			}
			if( !ret.conflicts.isEmpty() ) {
				return ret;
			}
		}
		for(String name : names) {
			FileSource src = from.getChild(Paths.checkName(name));
			if( !src.exists() ) {
				throw new IOException(name+" is not there");
			}
			String target = name;
			FileSource dest = to.getChild(name);
			if( dest.exists() ) {
				if( mode == Conflict.SKIP ) {
					ret.skipped++;
					continue;
				}
				if( mode == Conflict.RENAME ) {
					String[] be = isFolder(src) ? new String[] {name, ""} : splitExtension(name);
					target = unique(to, be[0], be[1]);
					dest = to.getChild(target);
				}
			}
			if( move ) {
				moveOne(src, dest, mode, ret);
			} else {
				ret.done += copyTree(src, dest, mode, ret);
			}
		}
		return ret;
	}

	private static void moveOne(FileSource src, FileSource dest, Conflict mode, Result result) throws IOException {
		if( dest.exists() ) {
			// (replace: a folder is merged into a folder, a file is written over)
			if( isFolder(src) && isFolder(dest) ) {
				result.done += copyTree(src, dest, mode, result);
				delete(src);
				return;
			}
			delete(dest);
		}
		if( src.getFileSourceFactory() == dest.getFileSourceFactory() && src.renameTo(dest) ) {
			result.done++;
			return;
		}
		result.done += copyTree(src, dest, mode, result);
		delete(src);
	}

	/** @return how many files and folders were made or written; a link to a folder is not copied */
	static int copyTree(FileSource from, FileSource to, Conflict mode, Result result) throws IOException {
		if( isFolder(from) ) {
			if( isLink(from) ) {
				result.skipped++;
				return 0;
			}
			int count = 0;
			if( !to.exists() ) {
				if( !to.mkdirs() ) {
					throw new IOException("Could not make the folder "+to.getName());
				}
				count++;
			} else if( !isFolder(to) ) {
				throw new IOException(to.getName()+" is a file, not a folder");
			}
			FileSource[] kids = from.listFiles();
			if( kids != null ) {
				for(FileSource k : kids) {
					count += copyTree(k, to.getChild(k.getName()), mode, result);
				}
			}
			return count;
		}
		if( to.exists() && mode == Conflict.SKIP ) {
			result.skipped++;
			return 0;
		}
		FileSourceCopy.copy(from, to);
		try {
			to.setLastModifiedTime(from.lastModified());
		} catch (IOException | RuntimeException e) {
			// (the time is a nicety: some file systems keep their own)
		}
		return 1;
	}

	// ---------------------------------------------------------------- text

	/** a file the page can't show as text: too big, or not UTF-8 text (the page offers to download it instead) */
	static class NotText extends IOException {
		private static final long serialVersionUID = 1L;

		NotText(String message) {
			super(message);
		}
	}

	/** the text of a file, and the time it was last changed (to tell an edit that someone else has changed under it) */
	static final class Text {
		final String text;
		final long modified;
		final long length;

		Text(String text, long modified, long length) {
			this.text = text;
			this.modified = modified;
			this.length = length;
		}
	}

	/** @return the file's text; it must be UTF-8 text no longer than maxBytes */
	static Text readText(FileSource f, long maxBytes) throws IOException {
		if( !f.isFile() ) {
			throw new IOException(f.getName()+" is not a file");
		}
		long length = f.length();
		if( length > maxBytes ) {
			throw new NotText(f.getName()+" is too big to open here ("+(length/1024)+" KB, the limit is "+(maxBytes/1024)+" KB)");
		}
		byte[] b = new byte[(int) length];
		try (InputStream in = f.getInputStream()) {
			int got = 0;
			while( got < b.length ) {
				int n = in.read(b, got, b.length-got);
				if( n < 0 ) {
					break;
				}
				got += n;
			}
			b = got == b.length ? b : Arrays.copyOf(b, got);
		}
		return new Text(decode(f.getName(), b), f.lastModified(), b.length);
	}

	private static String decode(String name, byte[] b) throws IOException {
		try {
			CharBuffer chars = StandardCharsets.UTF_8.newDecoder()
					.onMalformedInput(CodingErrorAction.REPORT).onUnmappableCharacter(CodingErrorAction.REPORT)
					.decode(ByteBuffer.wrap(b));
			String ret = chars.toString();
			if( ret.indexOf('\0') >= 0 ) {
				throw new NotText(name+" is not a text file");
			}
			return ret;
		} catch (CharacterCodingException e) {
			throw new NotText(name+" is not a UTF-8 text file");
		}
	}

	/**
	 * Writes text to the file.
	 *
	 * @param expected the time the file had when the page read it, or -1 to write over whatever is there
	 * @return false, with nothing written, when the file has changed since expected
	 */
	static boolean saveText(FileSource f, String text, long expected) throws IOException {
		if( expected >= 0 && f.exists() && f.lastModified() != expected ) {
			return false;
		}
		byte[] b = text.getBytes(StandardCharsets.UTF_8);
		try (OutputStream out = f.getOutputStream(false)) {
			out.write(b);
		}
		return true;
	}

	// ---------------------------------------------------------------- zip

	/** Writes the named children of folder as a zip: a folder with everything in it. */
	static void zip(FileSource folder, List<String> names, OutputStream out) throws IOException {
		ZipOutputStream zip = new ZipOutputStream(out, StandardCharsets.UTF_8);
		for(String name : names) {
			addToZip(zip, folder.getChild(Paths.checkName(name)), name);
		}
		zip.finish();
	}

	/** Writes the contents of folder as a zip, with its names at the top (not the folder's own name). */
	static void zipFolderContents(FileSource folder, OutputStream out) throws IOException {
		ZipOutputStream zip = new ZipOutputStream(out, StandardCharsets.UTF_8);
		FileSource[] kids = folder.listFiles();
		if( kids != null ) {
			for(FileSource k : kids) {
				addToZip(zip, k, k.getName());
			}
		}
		zip.finish();
	}

	private static void addToZip(ZipOutputStream zip, FileSource f, String path) throws IOException {
		if( isFolder(f) ) {
			if( isLink(f) ) {
				return;
			}
			ZipEntry e = new ZipEntry(path+"/");
			e.setTime(f.lastModified());
			zip.putNextEntry(e);
			zip.closeEntry();
			FileSource[] kids = f.listFiles();
			if( kids != null ) {
				for(FileSource k : kids) {
					addToZip(zip, k, path+"/"+k.getName());
				}
			}
			return;
		}
		ZipEntry e = new ZipEntry(path);
		e.setTime(f.lastModified());
		zip.putNextEntry(e);
		try (InputStream in = f.getInputStream()) {
			in.transferTo(zip);
		}
		zip.closeEntry();
	}

	/** Makes a zip of the named children of folder in folder; @return the name of the archive made */
	static String compress(FileSource folder, List<String> names) throws IOException {
		String base = names.size() == 1 ? splitExtension(names.get(0))[0] : "Archive";
		if( names.size() == 1 && isFolder(folder.getChild(names.get(0))) ) {
			base = names.get(0);
		}
		String zipName = unique(folder, base, ".zip");
		FileSource target = folder.getChild(zipName);
		try (OutputStream out = target.getOutputStream(false)) {
			zip(folder, names, out);
		} catch (IOException | RuntimeException e) {
			try {
				target.delete();
			} catch (IOException | RuntimeException ignored) {
				// (the first failure is the one to tell)
			}
			throw e;
		}
		return zipName;
	}

	// ---------------------------------------------------------------- expand

	/**
	 * Expands the archive into a new folder beside it, named from the archive (photos.zip: photos, photos 2 ...).
	 * A name that would lead out of the folder is made safe by the archive reader; links are not made.
	 *
	 * @param maxBytes the most to write in all (0: no limit), against an archive that is far bigger than it looks
	 * @return the name of the folder made
	 */
	static String expand(FileSource archive, long maxBytes) throws IOException {
		ArchiveFormat format = ArchiveFormats.forFileName(archive.getName());
		if( format == null || !archive.isFile() ) {
			throw new IOException(archive.getName()+" is not an archive that can be expanded");
		}
		FileSource folder = archive.getParentFile();
		String base = folderName(archive.getName(), format);
		String name = unique(folder, base, "");
		FileSource into = folder.getChild(name);
		if( !into.mkdir() ) {
			throw new IOException("Could not make the folder "+name);
		}
		long written = 0;
		try (SeekableSource src = FileSourceSources.open(archive); ArchiveReader reader = format.openReader(src)) {
			for(ArchiveEntry e : reader.getEntries()) {
				if( e.isSymbolicLink() || e.getPath().isEmpty() ) {
					continue;
				}
				FileSource dest = Paths.resolve(into, e.getPath());
				if( e.isDirectory() ) {
					dest.mkdirs();
					continue;
				}
				FileSource parent = dest.getParentFile();
				if( parent != null && !parent.exists() ) {
					parent.mkdirs();
				}
				try (InputStream in = reader.openStream(e); OutputStream out = dest.getOutputStream(false)) {
					byte[] buffer = new byte[64*1024];
					int n;
					while( (n = in.read(buffer)) >= 0 ) {
						written += n;
						if( maxBytes > 0 && written > maxBytes ) {
							throw new IOException("The archive holds more than "+(maxBytes/(1024*1024))+" MB: expanding it was stopped");
						}
						out.write(buffer, 0, n);
					}
				}
				if( e.getLastModified() > 0 ) {
					try {
						dest.setLastModifiedTime(e.getLastModified());
					} catch (IOException | RuntimeException ignored) {
						// (a nicety)
					}
				}
			}
		} catch (IOException | RuntimeException e) {
			// what was expanded before it failed stays, where it can be seen
			throw e instanceof IOException ? (IOException) e : new IOException(e);
		}
		return name;
	}

	/** The archive's name without the extension its format knows it by: photos.tar.gz is photos. */
	static String folderName(String archiveName, ArchiveFormat format) {
		String lower = archiveName.toLowerCase(Locale.ROOT);
		String longest = "";
		for(String ext : format.getExtensions()) {
			if( lower.endsWith("."+ext) && ext.length() > longest.length() ) {
				longest = ext;
			}
		}
		String name = longest.isEmpty() ? archiveName : archiveName.substring(0, archiveName.length()-longest.length()-1);
		return name.isEmpty() ? archiveName+" contents" : name;
	}
}
