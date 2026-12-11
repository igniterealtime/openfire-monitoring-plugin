/*
 * Copyright (C) 2008 Jive Software, 2024-2026 Ignite Realtime Foundation. All rights reserved.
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

import org.apache.commons.io.FileUtils;
import org.apache.lucene.analysis.Analyzer;
import org.apache.lucene.analysis.standard.StandardAnalyzer;
import org.apache.lucene.index.*;
import org.apache.lucene.search.IndexSearcher;
import org.apache.lucene.store.Directory;
import org.apache.lucene.store.FSDirectory;
import org.dom4j.DocumentFactory;
import org.dom4j.io.OutputFormat;
import org.dom4j.io.XMLWriter;
import org.jivesoftware.openfire.archive.MonitoringConstants;
import org.jivesoftware.openfire.reporting.util.TaskEngine;
import org.jivesoftware.util.SystemProperty;
import org.jivesoftware.util.XMLProperties;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Scanner;
import java.util.TimerTask;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

public abstract class LuceneIndexer
{
    protected final Logger Log;

    private final int schemaVersion;
    protected TaskEngine taskEngine;
    protected RebuildFuture rebuildFuture;
    private Path searchDir;
    private XMLProperties indexProperties;
    private Directory directory;
    private IndexSearcher searcher;
    private boolean stopped = false;
    private boolean rebuildInProgress = false;
    private TimerTask indexUpdater;

    private static final SystemProperty<Duration> UPDATE_INTERVAL = SystemProperty.Builder.ofType( Duration.class )
       .setKey("conversation.search.updateInterval" )
       .setDefaultValue( Duration.ofMinutes(5) )
       .setChronoUnit(ChronoUnit.MINUTES)
       .setDynamic( true )
       .setPlugin(MonitoringConstants.PLUGIN_NAME)
       .build();

    public static final SystemProperty<Boolean> ENABLED = SystemProperty.Builder.ofType( Boolean.class )
        .setKey("conversation.search.index-enabled")
        .setDefaultValue(true)
        .setDynamic(false)
        .setPlugin(MonitoringConstants.PLUGIN_NAME)
        .build();

    public LuceneIndexer(TaskEngine taskEngine, Path searchDir, String logName, int schemaVersion)
    {
        this.taskEngine = taskEngine;
        this.searchDir = searchDir;
        this.schemaVersion = schemaVersion;
        Log = LoggerFactory.getLogger(LuceneIndexer.class.getName() + "["+logName+"]");
    }

    public void start()
    {
        if (!ENABLED.getValue()) {
            Log.debug("Unable to start: indexing is disabled by configuration.");
            return;
        }

        Log.debug("Starting...");

        if (!Files.exists(searchDir))
        {
            try {
                Files.createDirectories(searchDir);
            } catch (IOException e) {
                Log.warn("Lucene index directory '{}' does not exist, but cannot be created!", searchDir, e);
            }
        }

        boolean indexCreated = false;
        try
        {
            indexProperties = loadPropertiesFile(searchDir);
            directory = FSDirectory.open(searchDir);
            if ( !DirectoryReader.indexExists(directory) )
            {
                Log.info("Unable to find a Lucene index in {}. rebuilding.", directory);
                // Create a new index.
                removeAndRebuildSearchDir();
                indexCreated = true;
            }
            else
            {
                Log.debug("Checking Lucene index...");

                try
                {
                    // See if the data on disk is of the schema version that we expect to be able to use.
                    // TODO make this optional through configuration.
                    final Path schemaVersionFile = searchDir.resolve("openfire-schema.version");
                    final Scanner scanner = new Scanner(schemaVersionFile);
                    int detectedSchemaVersion = -1;
                    if (scanner.hasNextInt())
                    {
                        detectedSchemaVersion = scanner.nextInt();
                    }
                    if ( detectedSchemaVersion < this.schemaVersion) {
                        Log.info("Lucene index using older schema version {}. Required version: {}. Removing and rebuilding.", detectedSchemaVersion, this.schemaVersion);
                        removeAndRebuildSearchDir();
                        indexCreated = true;
                    }
                }
                catch (FileNotFoundException | NoSuchFileException ex)
                {
                    Log.info("Unable to read index schema version. Removing and rebuilding.", ex);
                    removeAndRebuildSearchDir();
                    indexCreated = true;
                }

                if (!indexCreated)
                {
                    try
                    {
                        // See if we can read the format.
                        // TODO make this optional through configuration.
                        boolean isClean;
                        try (final CheckIndex check = new CheckIndex(directory))
                        {
                            check.setChecksumsOnly(true);
                            check.setDoSlowChecks(false);
                            check.setFailFast(true);
                            isClean = check.checkIndex().clean;
                            Log.info("Lucene index {} clean.", isClean ? "is" : "is not");
                        }
                        if (!isClean)
                        {
                            Log.info("Lucene index is not clean. Removing and rebuilding: {}", isClean);
                            removeAndRebuildSearchDir();
                            indexCreated = true;
                        }
                    }
                    catch (IndexFormatTooOldException ex)
                    {
                        Log.info("Format of Lucene index is to old. Removing and rebuilding.", ex);
                        removeAndRebuildSearchDir();
                        indexCreated = true;
                    }
                }
            }
        }
        catch ( IOException ioe )
        {
            Log.error("An exception occurred while initializing the Lucene index that is expected to exist in: {}", searchDir, ioe);
        }

        // If the index has never been updated, build it from scratch.
        if (getLastModified().equals(Instant.EPOCH)) {
            Log.info("Lucene index has never been modified. Removing and rebuilding.");
            indexCreated = true;
        }

        if (indexCreated) {
            taskEngine.submit(this::rebuildIndex);
        }

        indexUpdater = new TimerTask()
        {
            @Override
            public void run()
            {
                updateIndex();
            }
        };
        final Duration updateInterval = UPDATE_INTERVAL.getValue();
        taskEngine.schedule(indexUpdater, Duration.ofMinutes(1), updateInterval);
    }

    private void removeAndRebuildSearchDir() throws IOException {
        directory.close();
        FileUtils.deleteDirectory(searchDir.toFile());
        if (!Files.exists(searchDir))
        {
            try {
                Files.createDirectories(searchDir);
            } catch (IOException e) {
                Log.warn("Lucene index directory '{}' cannot be recreated!", searchDir, e);
            }
        }

        directory = FSDirectory.open(searchDir);
    }

    protected synchronized Instant getLastModified()
    {
        String modified = indexProperties.getProperty("lastModified");
        Log.debug("Last modification date: {}", modified);
        if ( modified != null )
        {
            try
            {
                return Instant.ofEpochMilli(Long.parseLong(modified));
            }
            catch ( NumberFormatException nfe )
            {
                Log.warn("Unable to parse 'last modification date' as number: {}", modified);
            }
        }
        Log.debug("Unable to parse 'last modification date' value. Returning EPOCH.");
        return Instant.EPOCH;
    }

    protected synchronized void setLastModified(Instant instant) {
        Log.debug("Updating modification date to: {}", instant);
        indexProperties.setProperty("lastModified", Long.toString(instant.toEpochMilli()));
    }

    public void stop()
    {
        Log.debug("Stopping...");
        stopped = true;
        if (indexUpdater != null) {
            indexUpdater.cancel();
            indexUpdater = null;
        }
        if ( searcher != null )
        {
            try
            {
                searcher.getIndexReader().close();
            }
            catch ( Exception e )
            {
                Log.warn("An exception occurred while trying to close the writer of the Lucene search index reader.", e);
            }
            searcher = null;
        }
        try
        {
            if (directory != null) {
                directory.close();
            }
        }
        catch ( Exception e )
        {
            Log.error(e.getMessage(), e);
        }
        directory = null;

        indexProperties = null;
        searchDir = null;
        rebuildFuture = null;
    }

    /**
     * Returns the total size of the search index (in bytes).
     *
     * @return the total size of the search index (in bytes).
     */
    public long getIndexSize()
    {
        File[] files = searchDir.toFile().listFiles(( dir, name ) -> {
            // Ignore the index properties file since it's not part of the index.
            return !name.equals("indexprops.xml");
        });
        if ( files == null )
        {
            // Search folder does not exist so size of index is 0
            return 0;
        }
        long size = 0;
        for ( File file : files )
        {
            size += file.length();
        }
        return size;
    }

    /**
     * Updates the search index with all new data since the last index update.
     */
    public void updateIndex()
    {
        if (!ENABLED.getValue()) {
            Log.debug("Unable to update: indexing is disabled by configuration.");
            return;
        }

        // Immediately return if the service has been stopped.
        if (stopped) {
            return;
        }

        // If we're currently rebuilding the index, return.
        if (rebuildInProgress) {
            Log.debug("Not updating Lucene index, as a rebuild is in progress.");
            return;
        }

        Log.debug("Updating the Lucene index...");
        final Instant start = Instant.now();

        final Analyzer analyzer = new StandardAnalyzer();
        final IndexWriterConfig iwc = new IndexWriterConfig(analyzer);
        iwc.setOpenMode(IndexWriterConfig.OpenMode.CREATE_OR_APPEND);

        try ( final IndexWriter writer = new IndexWriter(directory, iwc) )
        {
            final Instant since = getLastModified();
            final Instant lastModified = doUpdateIndex( writer, since );
            setLastModified(lastModified);

            final Duration duration = Duration.between( start, Instant.now() );
            Log.debug("Finished updating the Lucene index. Duration: {}. Last message timestamp was: {}, now is: {}", duration, since, lastModified);
        }
        catch (IOException ioe) {
            Log.error("An exception occurred while updating the Lucene index.", ioe);
        }
    }

    /**
     * Rebuilds the search index with all archived conversation data. This method returns
     * a Future that represents the status of the index rebuild process (also available
     * via {@link #getIndexRebuildProgress()}). The integer value
     * (values 0 through 100) represents the percentage of work done. If message archiving
     * is disabled, this method will return <tt>null</tt>.
     *
     * @return a Future to indicate the status of rebuilding the index or <tt>null</tt> if
     *      rebuilding the index is not possible.
     */
    public synchronized Future<Integer> rebuildIndex()
    {
        if (!ENABLED.getValue()) {
            Log.debug("Unable to rebuild: indexing is disabled by configuration.");
            return null;
        }

        // Immediately return if the service has been stopped.
        if (stopped) {
            return null;
        }

        // If a rebuild is already happening, return.
        if (rebuildInProgress) {
            return null;
        }

        rebuildInProgress = true;

        // Create a future to track the index rebuild progress.
        rebuildFuture = new RebuildFuture();

        // Create a runnable that will perform the actual rebuild work.
        Runnable rebuildTask = () -> {
            Log.debug("Rebuilding the Lucene index...");
            final Instant start = Instant.now();

            Log.debug("Removing old data from directory: {}", searchDir);
            try {
                FileUtils.cleanDirectory(searchDir.toFile());
                Files.write(searchDir.resolve("openfire-schema.version"), String.valueOf(this.schemaVersion).getBytes());
                indexProperties = loadPropertiesFile(searchDir);
            } catch ( IOException e ) {
                Log.warn("An exception occurred while trying to clean directory '{}' as part of a rebuild of the Lucene index that's in it.", searchDir, e);
            }

            final Analyzer analyzer = new StandardAnalyzer();
            final IndexWriterConfig iwc = new IndexWriterConfig(analyzer);
            iwc.setOpenMode(IndexWriterConfig.OpenMode.CREATE); // force re-create (as opposed to CREATE_OR_APPEND)

            try ( final IndexWriter writer = new IndexWriter(directory, iwc) )
            {
                final Instant newest = doRebuildIndex(writer);
                setLastModified(newest);

                final Duration duration = Duration.between(start, Instant.now());
                Log.debug("Finished rebuilding the Lucene index. Duration: {}", duration);

                // Release searcher for it to be re-initialized upon next use (without this, a reference to the old index
                // will prevent it from being removed, resulting in duplicates and increased disk usage).
                if ( searcher != null ) {
                    searcher.getIndexReader().close();
                    searcher = null;
                }
            }
            catch (Exception ioe) {
                Log.error("An exception occurred while rebuilding the Lucene index.", ioe);
            } finally {
                // Done rebuilding the index, so reset state.
                rebuildFuture = null;
                rebuildInProgress = false;
            }
        };
        taskEngine.submit(rebuildTask);

        return rebuildFuture;
    }

    /**
     * Updates the index with all new conversation data since the last index update.
     *
     * @param writer The instance used to modify the index data (cannot be null).
     * @param lastModified The date up until the index has been updated (cannot be null)
     * @return the date of the up until the index has been updated after processing (never null).
     */
    protected abstract Instant doUpdateIndex( final IndexWriter writer, Instant lastModified ) throws IOException;

    /**
     * Updates the index with all conversations that are available. This effectively rebuilds the index.
     *
     * @param writer The instance used to modify the index data (cannot be null).
     * @return the date of the up until the index has been updated after processing (never null).
     */
    public abstract Instant doRebuildIndex( final IndexWriter writer ) throws IOException;

    /**
     * Returns a Future representing the status of an index rebuild operation. This is the
     * same Future returned by the {@link #rebuildIndex()} method; access is provided via
     * this method as a convenience. If the index is not currently being rebuilt, this method
     * will return <tt>null</tt>.
     *
     * @return a Future that represents the index rebuild status or <tt>null</tt> if the
     * index is not being rebuilt.
     */
    public Future<Integer> getIndexRebuildProgress()
    {
        return rebuildFuture;
    }

    /**
     * Returns an IndexSearcher to search the archive index.
     *
     * @return an IndexSearcher.
     * @throws IOException if an IOException occurs.
     */
    public synchronized IndexSearcher getSearcher() throws IOException
    {
        if (!ENABLED.getValue()) {
            Log.debug("Unable to get index: indexing is disabled by configuration.");
            return null;
        }

        // If the searcher hasn't been instantiated, create it.
        if ( searcher == null )
        {
            DirectoryReader reader = DirectoryReader.open(directory);
            searcher = new IndexSearcher(reader);
        }
        // See if the searcher needs to be closed due to the index being updated.
        final DirectoryReader replacement = DirectoryReader.openIfChanged((DirectoryReader) searcher.getIndexReader());
        if ( replacement != null )
        {
            Log.debug("Returning new Index Searcher (as index was updated)");
            searcher.getIndexReader().close();
            searcher = new IndexSearcher(replacement);
        }
        return searcher;
    }

    /**
     * Loads the search properties from the properties file in the search directory. The file is created when it does
     * not exist, and recreated when it cannot be read, for example when a crash left it empty. A recreated file has
     * no last modification date, which causes the index to be rebuilt.
     *
     * @param searchDir the directory that holds the index and its properties file.
     * @return the search properties.
     * @throws IOException when the properties file cannot be created or read.
     */
    XMLProperties loadPropertiesFile( Path searchDir ) throws IOException
    {
        final Path indexPropertiesFile = searchDir.resolve("indexprops.xml");
        try
        {
            return new XMLProperties(indexPropertiesFile);
        }
        catch ( NoSuchFileException e )
        {
            // XMLProperties restores a file left behind by an interrupted save before it reports that none exists.
            Log.debug("No Lucene property file {} exists. Creating it.", indexPropertiesFile);
            createPropertiesFile(indexPropertiesFile);
            return new XMLProperties(indexPropertiesFile);
        }
        catch ( IOException e )
        {
            Log.warn("Unable to read the Lucene property file {}. Recreating it, which causes the index to be rebuilt.", indexPropertiesFile, e);
            createPropertiesFile(indexPropertiesFile);
            return new XMLProperties(indexPropertiesFile);
        }
    }

    /**
     * Writes a properties file that holds no properties, replacing any existing file.
     *
     * @param indexPropertiesFile the file to write.
     */
    private void createPropertiesFile( Path indexPropertiesFile )
    {
        final org.dom4j.Document doc = DocumentFactory.getInstance().createDocument(
            DocumentFactory.getInstance().createElement("search"));
        try ( Writer out = Files.newBufferedWriter(indexPropertiesFile, StandardCharsets.UTF_8) )
        {
            final XMLWriter outputter = new XMLWriter(out, OutputFormat.createPrettyPrint());
            outputter.write(doc);
            outputter.flush();
        }
        catch ( Exception e )
        {
            Log.error("An exception occurred while trying to create the Lucene property file: {}", indexPropertiesFile, e);
        }
    }

    /**
     * A Future class to track the status of index rebuilding.
     */
    protected static class RebuildFuture implements Future<Integer>
    {

        private int percentageDone = 0;

        public boolean cancel( boolean mayInterruptIfRunning )
        {
            // Don't allow cancels.
            return false;
        }

        public boolean isCancelled()
        {
            return false;
        }

        public boolean isDone()
        {
            return percentageDone == 100;
        }

        public Integer get() throws InterruptedException, ExecutionException
        {
            return percentageDone;
        }

        public Integer get( long timeout, TimeUnit unit ) throws InterruptedException,
            ExecutionException, TimeoutException
        {
            return percentageDone;
        }

        /**
         * Sets the percentage done.
         *
         * @param percentageDone the percentage done.
         */
        public void setPercentageDone( int percentageDone )
        {
            if ( percentageDone < 0 || percentageDone > 100 )
            {
                throw new IllegalArgumentException("Invalid value: " + percentageDone);
            }
            this.percentageDone = percentageDone;
        }
    }
}
