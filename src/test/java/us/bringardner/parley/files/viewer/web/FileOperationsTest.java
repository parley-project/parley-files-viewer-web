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

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import us.bringardner.parley.files.FileSource;
import us.bringardner.parley.files.tree.ConfinedFileSourceFactory;

/** The viewer's file work, on a folder confined the way the FTP server confines a user's. */
public class FileOperationsTest {

	@TempDir
	File temp;

	private FileSource root;

	@BeforeEach
	public void setUp() throws IOException {
		File home = new File(temp, "home");
		assertTrue(home.mkdirs());
		root = new ConfinedFileSourceFactory(FileSource.of(home)).createFileSource("/");
		write("a.txt", "alpha");
		write("b.txt", "beta");
		assertTrue(root.getChild("docs").mkdir());
		write("docs/c.txt", "gamma needle");
		assertTrue(root.getChild("docs/deep").mkdir());
		write("docs/deep/d.bin", "x\0y");
	}

	private void write(String path, String text) throws IOException {
		try (OutputStream out = root.getChild(path).getOutputStream(false)) {
			out.write(text.getBytes(StandardCharsets.UTF_8));
		}
	}

	private String read(String path) throws IOException {
		try (InputStream in = root.getChild(path).getInputStream()) {
			return new String(in.readAllBytes(), StandardCharsets.UTF_8);
		}
	}

	private static List<String> names(FileSource folder) throws IOException {
		List<String> ret = new ArrayList<>();
		for(FileSource f : FileOperations.list(folder)) {
			ret.add(f.getName());
		}
		return ret;
	}

	@Test
	public void listsFoldersFirstThenByName() throws Exception {
		assertEquals(Arrays.asList("docs", "a.txt", "b.txt"), names(root));
	}

	@Test
	public void pathsCannotLeaveTheTop() throws Exception {
		assertThrows(IOException.class, () -> Paths.resolve(root, "/../secret.txt"));
		assertThrows(IOException.class, () -> Paths.resolve(root, "/docs/../../x"));
		assertThrows(IOException.class, () -> Paths.checkName("a/b"));
		assertThrows(IOException.class, () -> Paths.checkName("a\\b"));
		assertThrows(IOException.class, () -> Paths.checkName("bad\u0000name"));
		assertThrows(IOException.class, () -> Paths.checkName(".."));
		assertEquals("/docs/deep", Paths.clean("docs//deep/"));
		assertEquals("/", Paths.clean(""));
		assertTrue(Paths.isSameOrBelow("/docs", "/docs/deep"));
		assertFalse(Paths.isSameOrBelow("/docs", "/docs2"));
	}

	@Test
	public void makesRenamesAndDeletes() throws Exception {
		FileOperations.mkdir(root, "new");
		assertThrows(IOException.class, () -> FileOperations.mkdir(root, "new"));
		FileOperations.newFile(root, "n.txt");
		FileOperations.rename(root, "n.txt", "m.txt");
		assertTrue(root.getChild("m.txt").exists());
		assertThrows(IOException.class, () -> FileOperations.rename(root, "m.txt", "a.txt"));
		assertEquals(4, FileOperations.delete(root.getChild("docs")));
		assertFalse(root.getChild("docs").exists());
	}

	@Test
	public void copyAndMoveSayWhatIsInTheWay() throws Exception {
		FileOperations.mkdir(root, "target");
		FileSource target = root.getChild("target");
		write("target/a.txt", "old");
		FileOperations.Result r = FileOperations.copy(root, Arrays.asList("a.txt", "b.txt"), target, FileOperations.Conflict.FAIL);
		assertEquals(Arrays.asList("a.txt"), r.conflicts);
		assertFalse(target.getChild("b.txt").exists(), "nothing is copied while something is in the way");
		r = FileOperations.copy(root, Arrays.asList("a.txt", "b.txt"), target, FileOperations.Conflict.SKIP);
		assertEquals(1, r.done);
		assertEquals(1, r.skipped);
		assertEquals("old", read("target/a.txt"));
		FileOperations.copy(root, Arrays.asList("a.txt"), target, FileOperations.Conflict.REPLACE);
		assertEquals("alpha", read("target/a.txt"));
		FileOperations.copy(root, Arrays.asList("a.txt"), target, FileOperations.Conflict.RENAME);
		assertEquals("alpha", read("target/a 2.txt"));
		FileOperations.move(root, Arrays.asList("docs"), target, FileOperations.Conflict.FAIL);
		assertFalse(root.getChild("docs").exists());
		assertEquals("gamma needle", read("target/docs/c.txt"));
		assertEquals("x\0y", read("target/docs/deep/d.bin"));
	}

	@Test
	public void textIsReadAndSavedWithoutOverwritingSomeoneElsesChange() throws Exception {
		FileOperations.Text t = FileOperations.readText(root.getChild("a.txt"), 1024);
		assertEquals("alpha", t.text);
		assertTrue(FileOperations.saveText(root.getChild("a.txt"), "alpha 2", t.modified));
		write("a.txt", "someone else");
		root.getChild("a.txt").setLastModifiedTime(t.modified + 60_000);
		assertFalse(FileOperations.saveText(root.getChild("a.txt"), "mine", t.modified), "changed since it was read");
		assertEquals("someone else", read("a.txt"));
		assertTrue(FileOperations.saveText(root.getChild("a.txt"), "mine", -1));
		assertEquals("mine", read("a.txt"));
		assertThrows(IOException.class, () -> FileOperations.readText(root.getChild("docs/deep/d.bin"), 1024), "binary");
		assertThrows(IOException.class, () -> FileOperations.readText(root.getChild("a.txt"), 2), "too big");
	}

	@Test
	public void zipsAndExpands() throws Exception {
		ByteArrayOutputStream bytes = new ByteArrayOutputStream();
		FileOperations.zip(root, Arrays.asList("docs", "a.txt"), bytes);
		List<String> entries = new ArrayList<>();
		try (ZipInputStream in = new ZipInputStream(new java.io.ByteArrayInputStream(bytes.toByteArray()))) {
			for(ZipEntry e = in.getNextEntry(); e != null; e = in.getNextEntry()) {
				entries.add(e.getName());
			}
		}
		assertTrue(entries.containsAll(Arrays.asList("docs/", "docs/c.txt", "docs/deep/d.bin", "a.txt")), entries.toString());

		String zip = FileOperations.compress(root, Arrays.asList("docs"));
		assertEquals("docs.zip", zip);
		assertEquals("docs 2.zip", FileOperations.compress(root, Arrays.asList("docs")));
		assertTrue(FileOperations.isArchive(root.getChild("docs.zip")));
		String made = FileOperations.expand(root.getChild("docs.zip"), 1024*1024);
		assertEquals("docs 2", made, "docs is taken, so the folder is numbered");
		assertEquals("gamma needle", read(made+"/docs/c.txt"));
		assertThrows(IOException.class, () -> FileOperations.expand(root.getChild("a.txt"), 0));
		assertThrows(IOException.class, () -> FileOperations.expand(root.getChild("docs.zip"), 3), "bigger than the limit");
	}

	private FileSearch search(String name, String content) throws IOException {
		FileSearch s = new FileSearch();
		s.name = name;
		s.content = content;
		s.limit = 100;
		s.deadline = System.currentTimeMillis() + 10_000;
		s.run(root, "/");
		return s;
	}

	private static List<String> paths(FileSearch s) {
		List<String> ret = new ArrayList<>();
		for(FileSearch.Hit h : s.hits) {
			ret.add(h.path);
		}
		ret.sort(null);
		return ret;
	}

	@Test
	public void searchesByNameTypeSizeAndContent() throws Exception {
		assertEquals(Arrays.asList("/a.txt", "/b.txt", "/docs/c.txt"), paths(search("*.txt", "")));
		assertEquals(Arrays.asList("/docs", "/docs/deep"), paths(search("D", "")).subList(0, 2), "a part of a name, any case");
		assertEquals(Arrays.asList("/docs/c.txt"), paths(search("", "NEEDLE")));
		assertEquals(Arrays.asList("/docs/c.txt"), paths(search("c.???", "")));

		FileSearch s = new FileSearch();
		s.type = "folder";
		s.limit = 100;
		s.deadline = System.currentTimeMillis() + 10_000;
		s.run(root, "/");
		assertEquals(Arrays.asList("/docs", "/docs/deep"), paths(s));

		s = new FileSearch();
		s.sizeOp = FileSearch.Operator.GREATER_THAN;
		s.size1 = 8;
		s.limit = 100;
		s.deadline = System.currentTimeMillis() + 10_000;
		s.run(root, "/");
		assertEquals(Arrays.asList("/docs/c.txt"), paths(s));

		s = new FileSearch();
		s.limit = 2;
		s.deadline = System.currentTimeMillis() + 10_000;
		s.run(root, "/");
		assertTrue(s.truncated);
		assertEquals(2, s.hits.size());
	}
}
