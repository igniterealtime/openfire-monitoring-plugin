/*
 * Copyright (C) 2026 Ignite Realtime Foundation. All rights reserved.
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */
package org.jivesoftware.openfire.index;

import org.apache.lucene.index.IndexWriter;
import org.jivesoftware.openfire.XMPPServer;
import org.jivesoftware.openfire.container.PluginManager;
import org.jivesoftware.util.XMLProperties;
import org.junit.AfterClass;
import org.junit.BeforeClass;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.Optional;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Verifies how {@link LuceneIndexer} loads the properties file that is stored with its index.
 */
public class LuceneIndexerTest
{
    @Rule
    public final TemporaryFolder searchDir = new TemporaryFolder();

    /**
     * Installs a stand-in server before {@link LuceneIndexer} is loaded. Its settings belong to this plugin, and
     * creating such a setting looks up the plugin through the server.
     */
    @BeforeClass
    public static void setUpServer()
    {
        final PluginManager pluginManager = mock(PluginManager.class);
        when(pluginManager.getPluginByName(anyString())).thenReturn(Optional.empty());
        final XMPPServer server = mock(XMPPServer.class);
        when(server.getPluginManager()).thenReturn(pluginManager);
        XMPPServer.setInstance(server);
    }

    /**
     * Removes the stand-in server, so that it does not affect other tests.
     */
    @AfterClass
    public static void tearDownServer()
    {
        XMPPServer.setInstance(null);
    }

    /**
     * Checks that an empty properties file, as a crash can leave behind, is replaced by a file that can be used.
     */
    @Test
    public void testEmptyPropertiesFileIsRecreated() throws IOException
    {
        // Setup test fixture.
        final Path file = searchDir.getRoot().toPath().resolve("indexprops.xml");
        Files.writeString(file, "", StandardCharsets.UTF_8);
        final LuceneIndexer indexer = createIndexer();

        // Execute system under test.
        final XMLProperties result = indexer.loadPropertiesFile(searchDir.getRoot().toPath());

        // Verify result.
        assertNull("An empty properties file should be replaced by one without a last modification date, so that the index is rebuilt", result.getProperty("lastModified"));
        assertTrue("The recreated properties file should be written to disk, so that it is read on the next start", Files.size(file) > 0);
    }

    /**
     * Checks that a properties file that holds incomplete XML is replaced by a file that can be used.
     */
    @Test
    public void testIncompletePropertiesFileIsRecreated() throws IOException
    {
        // Setup test fixture.
        final Path file = searchDir.getRoot().toPath().resolve("indexprops.xml");
        Files.writeString(file, "<search><lastModified>1234", StandardCharsets.UTF_8);
        final LuceneIndexer indexer = createIndexer();

        // Execute system under test.
        final XMLProperties result = indexer.loadPropertiesFile(searchDir.getRoot().toPath());

        // Verify result.
        assertNull("A properties file with incomplete XML should be replaced by one without a last modification date, so that the index is rebuilt", result.getProperty("lastModified"));
        assertFalse("The incomplete content should be replaced on disk, so that it is not read again on the next start", Files.readString(file, StandardCharsets.UTF_8).contains("1234"));
    }

    /**
     * Checks that a missing properties file is created.
     */
    @Test
    public void testMissingPropertiesFileIsCreated() throws IOException
    {
        // Setup test fixture.
        final Path file = searchDir.getRoot().toPath().resolve("indexprops.xml");
        final LuceneIndexer indexer = createIndexer();

        // Execute system under test.
        final XMLProperties result = indexer.loadPropertiesFile(searchDir.getRoot().toPath());

        // Verify result.
        assertNull("A new properties file should have no last modification date, so that the index is built", result.getProperty("lastModified"));
        assertTrue("A missing properties file should be created on disk", Files.exists(file));
    }

    /**
     * Checks that a properties file that can be read is used as it is, keeping its last modification date.
     */
    @Test
    public void testValidPropertiesFileIsKept() throws IOException
    {
        // Setup test fixture.
        final Path file = searchDir.getRoot().toPath().resolve("indexprops.xml");
        final String content = "<search><lastModified>1234</lastModified></search>";
        Files.writeString(file, content, StandardCharsets.UTF_8);
        final LuceneIndexer indexer = createIndexer();

        // Execute system under test.
        final XMLProperties result = indexer.loadPropertiesFile(searchDir.getRoot().toPath());

        // Verify result.
        assertEquals("A readable properties file should keep its last modification date, so that the index is not rebuilt", "1234", result.getProperty("lastModified"));
        assertEquals("A readable properties file should not be rewritten", content, Files.readString(file, StandardCharsets.UTF_8));
    }

    /**
     * Checks that a properties file that an interrupted save left only as a temporary file is restored from it,
     * keeping its last modification date.
     */
    @Test
    public void testPropertiesFileIsRestoredFromTemporaryFile() throws IOException
    {
        // Setup test fixture.
        final Path tempFile = searchDir.getRoot().toPath().resolve("indexprops.xml.tmp");
        Files.writeString(tempFile, "<search><lastModified>1234</lastModified></search>", StandardCharsets.UTF_8);
        final LuceneIndexer indexer = createIndexer();

        // Execute system under test.
        final XMLProperties result = indexer.loadPropertiesFile(searchDir.getRoot().toPath());

        // Verify result.
        assertEquals("A properties file restored from its temporary file should keep its last modification date, so that the index is not rebuilt", "1234", result.getProperty("lastModified"));
        assertFalse("The temporary file should be used to restore the properties file", Files.exists(tempFile));
    }

    /**
     * Creates an indexer for the temporary search directory, of which no method that indexes anything is used.
     *
     * @return an indexer.
     */
    private LuceneIndexer createIndexer()
    {
        return new LuceneIndexer(null, searchDir.getRoot().toPath(), "TEST", 1)
        {
            @Override
            protected Instant doUpdateIndex(final IndexWriter writer, final Instant lastModified)
            {
                throw new UnsupportedOperationException();
            }

            @Override
            public Instant doRebuildIndex(final IndexWriter writer)
            {
                throw new UnsupportedOperationException();
            }
        };
    }
}
