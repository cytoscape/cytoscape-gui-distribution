package org.cytoscape.launcher.internal;

/*
 * #%L
 * Cytoscape Launcher
 * $Id:$
 * $HeadURL:$
 * %%
 * Copyright (C) 2006 - 2026 The Cytoscape Consortium
 * %%
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU Lesser General Public License as
 * published by the Free Software Foundation, either version 2.1 of the
 * License, or (at your option) any later version.
 *
 * This program is distributed in the hope that it will be useful,
 * but WITHOUT ANY WARRANTY; without even the implied warranty of
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the
 * GNU General Lesser Public License for more details.
 *
 * You should have received a copy of the GNU General Lesser Public
 * License along with this program.  If not, see
 * <http://www.gnu.org/licenses/lgpl-2.1.html>.
 * #L%
 */

import java.io.File;
import java.io.IOException;
import java.io.Reader;
import java.io.Writer;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Comparator;
import java.util.Objects;
import java.util.Properties;
import java.util.stream.Stream;

/**
 * Decides, before Karaf starts, whether the OSGi bundle cache (karaf_data/cache) left by the previous launch can be
 * reused, and deletes it if not. Reusing it saves several seconds per start, because the framework doesn't have to
 * reinstall and re-resolve every bundle.
 * <p>
 * The cache is deleted when:
 * <ul>
 * <li>the {@value #CLEAN_PROPERTY} system property is true;</li>
 * <li>this is a SNAPSHOT build, unless {@value #KEEP_SNAPSHOT_PROPERTY} is true, because developers replace
 *     bundles in their local Maven repository without rebuilding the distribution;</li>
 * <li>the previous session didn't shut down cleanly ({@value #ACTIVE_SESSION_FILE} is still there), in case the
 *     cache was left in a bad state;</li>
 * <li>the cache was created by a different build, Java runtime or installation of Cytoscape. All installations
 *     share the same karaf_data directory.</li>
 * </ul>
 */
final class BundleCacheValidator {

	static final String CLEAN_PROPERTY = "cytoscape.cleanCache";
	static final String KEEP_SNAPSHOT_PROPERTY = "cytoscape.keepSnapshotCache";

	/** Written by application-impl when Cytoscape starts and deleted by its ShutdownHandler on a clean exit. */
	static final String ACTIVE_SESSION_FILE = "tracker.active.session";

	static final String BUILD_FILE = "cytoscape-build.properties";
	static final String STAMP_FILE = "cache-stamp.properties";
	static final String CACHE_DIR = "cache";

	private final File karafData;
	private final File karafEtc;
	private final File configDir;

	BundleCacheValidator(File karafData, File karafEtc, File configDir) {
		this.karafData = karafData;
		this.karafEtc = karafEtc;
		this.configDir = configDir;
	}

	/**
	 * Deletes the bundle cache if it can't be reused, and records the stamp of this build.
	 * @return why the cache was deleted, or null if it was kept
	 */
	String validate() {
		var cacheDir = new File(karafData, CACHE_DIR);
		var stampFile = new File(karafData, STAMP_FILE);
		var stamp = currentStamp();
		var reason = reasonToClean(cacheDir, stampFile, stamp);
		deleteLeftovers();

		if (reason == null)
			return null;

		try {
			if (cacheDir.exists())
				delete(cacheDir.toPath());
		} catch (IOException e) {
			System.err.println("Couldn't delete bundle cache " + cacheDir + ": " + e);
			stampFile.delete(); // Try again next time.
			return reason;
		}

		if (stamp != null)
			writeStamp(stampFile, stamp);
		else
			stampFile.delete();

		return reason;
	}

	private String reasonToClean(File cacheDir, File stampFile, Properties stamp) {
		if (Boolean.getBoolean(CLEAN_PROPERTY))
			return CLEAN_PROPERTY + " is set";
		if (stamp == null)
			return BUILD_FILE + " is missing";

		var version = stamp.getProperty("cytoscape.version", "");
		if (version.endsWith("-SNAPSHOT") && !Boolean.getBoolean(KEEP_SNAPSHOT_PROPERTY))
			return "SNAPSHOT build";
		if (new File(configDir, ACTIVE_SESSION_FILE).exists())
			return "previous session didn't shut down cleanly";
		if (!cacheDir.exists())
			return "no cache";
		if (!stamp.equals(readStamp(stampFile)))
			return "cache is from a different build";

		return null;
	}

	/** The values that must match for the cache to be reused, or null if this build doesn't identify itself. */
	private Properties currentStamp() {
		var build = readProperties(new File(karafEtc, BUILD_FILE));
		if (build == null)
			return null;

		var stamp = new Properties();
		stamp.putAll(build);
		stamp.setProperty("java.runtime.version", System.getProperty("java.runtime.version", ""));
		stamp.setProperty("karaf.etc", canonicalPath(karafEtc));

		return stamp;
	}

	private static Properties readStamp(File file) {
		var props = readProperties(file);
		return props != null ? props : new Properties();
	}

	private static Properties readProperties(File file) {
		if (!file.isFile())
			return null;

		try (Reader reader = Files.newBufferedReader(file.toPath())) {
			var props = new Properties();
			props.load(reader);
			return props;
		} catch (IOException e) {
			System.err.println("Couldn't read " + file + ": " + e);
			return null;
		}
	}

	private static void writeStamp(File file, Properties stamp) {
		try {
			Files.createDirectories(file.getParentFile().toPath());

			try (Writer writer = Files.newBufferedWriter(file.toPath())) {
				stamp.store(writer, "Identifies the build that created the bundle cache; written by the Cytoscape launcher");
			}
		} catch (IOException e) {
			System.err.println("Couldn't write " + file + ": " + e);
		}
	}

	/**
	 * Empties karaf_data/tmp, the JVM's temporary directory. Karaf used to do this on every launch (karaf.clean.all),
	 * and things like JavaFX and the search index leave new files there each session.
	 */
	void clearTempDirectory() {
		var tmp = new File(karafData, "tmp");
		var files = tmp.listFiles();
		if (files == null)
			return;

		for (var file : files) {
			try (Stream<Path> paths = Files.walk(file.toPath())) {
				paths.sorted(Comparator.reverseOrder()).map(Path::toFile).forEach(File::delete);
			} catch (IOException e) {
				System.err.println("Couldn't delete " + file + ": " + e);
			}
		}
	}

	/** Removes caches that an earlier launch moved aside but couldn't finish deleting. */
	private void deleteLeftovers() {
		var leftovers = karafData.listFiles((dir, name) -> name.startsWith(CACHE_DIR + ".delete-"));
		if (leftovers == null)
			return;

		for (var dir : leftovers) {
			try (Stream<Path> paths = Files.walk(dir.toPath())) {
				paths.sorted(Comparator.reverseOrder()).map(Path::toFile).forEach(File::delete);
			} catch (IOException e) {
				System.err.println("Couldn't delete " + dir + ": " + e);
			}
		}
	}

	/** Moves the directory aside first, so a failed deletion can't leave a partial cache for Felix to use. */
	private static void delete(Path dir) throws IOException {
		var trash = dir.resolveSibling(dir.getFileName() + ".delete-" + System.currentTimeMillis());
		Files.move(dir, trash);

		try (Stream<Path> paths = Files.walk(trash)) {
			paths.sorted(Comparator.reverseOrder()).map(Path::toFile).forEach(File::delete);
		}

		if (Files.exists(trash))
			System.err.println("Couldn't delete all of " + trash);
	}

	private static String canonicalPath(File file) {
		try {
			return file.getCanonicalPath();
		} catch (IOException e) {
			return Objects.toString(file.getAbsolutePath());
		}
	}
}
