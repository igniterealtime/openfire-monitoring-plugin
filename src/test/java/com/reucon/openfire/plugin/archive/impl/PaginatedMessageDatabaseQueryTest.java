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
package com.reucon.openfire.plugin.archive.impl;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.xmpp.packet.JID;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;

import static org.junit.Assert.assertEquals;

/**
 * Verifies that {@link PaginatedMessageDatabaseQuery} returns each archived private ("whisper") message exactly
 * once when a query filters by occupant nickname, even when the occupant has rejoined the room (and so has more
 * than one row in {@code ofConParticipant} for the same conversation). See
 * <a href="https://github.com/igniterealtime/openfire-monitoring-plugin/issues/472">issue 472</a>.
 *
 * The tests run the SQL that {@link PaginatedMessageDatabaseQuery} builds and binds against an in-memory HSQLDB
 * database that uses the plugin's own HSQLDB schema, so that they don't need a running Openfire server.
 */
public class PaginatedMessageDatabaseQueryTest
{
    private static final Path SCHEMA = Path.of("src", "database", "monitoring_hsqldb.sql");

    private static final JID OWNER = new JID("owner@example.com");
    // A full occupant JID: the resource ("bob") is the nickname the private message filter matches on.
    private static final JID WITH_NICKNAME = new JID("room@conference.example.com/bob");
    private static final long CONVERSATION_ID = 1L;
    private static final long MESSAGE_ID = 42L;
    private static final long SENT_DATE = 1_000L;

    private Connection connection;

    @Before
    public void setUp() throws SQLException, IOException
    {
        // A fresh, uniquely-named in-memory database per test avoids any state leaking between tests.
        connection = DriverManager.getConnection(
            "jdbc:hsqldb:mem:" + getClass().getSimpleName() + System.nanoTime(), "SA", "");
        try (Statement stmt = connection.createStatement()) {
            // The schema script registers its version in this Openfire table.
            stmt.execute("CREATE TABLE ofVersion (name VARCHAR(50) NOT NULL, version INTEGER NOT NULL)");
            for (final String statement : readStatements(SCHEMA)) {
                stmt.execute(statement);
            }

            // A room conversation, so that the private-message filter applies.
            stmt.execute("INSERT INTO ofConversation (conversationID, roomID, room, isExternal, startDate, lastActivity, messageCount) VALUES ("
                + CONVERSATION_ID + ", 100, 'room@conference.example.com', 0, 0, " + SENT_DATE + ", 1)");
            // The occupant ("bob") rejoined the room once during the conversation: two participant rows for the
            // same (conversationID, bareJID), as described in issue 472.
            stmt.execute("INSERT INTO ofConParticipant (conversationID, joinedDate, bareJID, jidResource, nickname) VALUES ("
                + CONVERSATION_ID + ", 0, 'bob@example.com', 'phone', 'bob')");
            stmt.execute("INSERT INTO ofConParticipant (conversationID, joinedDate, bareJID, jidResource, nickname) VALUES ("
                + CONVERSATION_ID + ", 500, 'bob@example.com', 'phone', 'bob')");
            // One private message, from bob (the occupant with two participant rows) to the archive owner.
            stmt.execute("INSERT INTO ofMessageArchive "
                + "(messageID, conversationID, fromJID, toJID, sentDate, body, isPMforJID) VALUES ("
                + MESSAGE_ID + ", " + CONVERSATION_ID + ", 'bob@example.com', "
                + "'room@conference.example.com', " + SENT_DATE + ", 'hello', 'owner@example.com')");
        }
    }

    @After
    public void tearDown() throws SQLException
    {
        connection.close();
    }

    /**
     * Checks that a private message from an occupant who rejoined the room is returned once, not once per
     * participant row of that occupant.
     */
    @Test
    public void testPrivateMessageWithRejoinedOccupantIsReturnedOnceInPage() throws SQLException
    {
        // Setup test fixture.
        final PaginatedMessageDatabaseQuery query =
            new PaginatedMessageDatabaseQuery(new Date(0), new Date(SENT_DATE + 1), OWNER, WITH_NICKNAME);
        final List<Long> messageIDs = new ArrayList<>();

        // Execute system under test.
        try (PreparedStatement pstmt = connection.prepareStatement(query.buildQueryForMessages(null, null, 10, false))) {
            query.bindCommonParameters(pstmt);
            try (ResultSet rs = pstmt.executeQuery()) {
                while (rs.next()) {
                    messageIDs.add(rs.getLong("messageID"));
                }
            }
        }

        // Verify result.
        assertEquals("A message from an occupant with two participant rows (one rejoin) should be returned once, not once per participant row",
            List.of(MESSAGE_ID), messageIDs);
    }

    /**
     * Reads the SQL statements from a schema script.
     *
     * @param script the script, of which the statements are separated by semicolons.
     * @return the statements, in the order in which they appear in the script.
     */
    private static List<String> readStatements(final Path script) throws IOException
    {
        final List<String> statements = new ArrayList<>();
        for (final String statement : Files.readString(script, StandardCharsets.UTF_8).split(";")) {
            if (!statement.isBlank()) {
                statements.add(statement.strip());
            }
        }
        return statements;
    }
}
