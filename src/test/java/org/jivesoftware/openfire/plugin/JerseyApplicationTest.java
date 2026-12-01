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
package org.jivesoftware.openfire.plugin;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.glassfish.jersey.server.ResourceConfig;
import org.glassfish.jersey.test.JerseyTest;
import org.jivesoftware.openfire.archive.ConversationInfo;
import org.junit.Test;

import javax.ws.rs.GET;
import javax.ws.rs.Path;
import javax.ws.rs.Produces;
import javax.ws.rs.core.Application;
import javax.ws.rs.core.MediaType;
import javax.ws.rs.core.Response;
import java.util.HashMap;
import java.util.Map;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

/**
 * Verifies that the classes of {@link JerseyApplication} deploy in a Jersey container, and that the JSON provider
 * that Jersey discovers on the plugin's classpath serialises the types returned by
 * {@link org.jivesoftware.openfire.plugin.service.MonitoringAPI} in the shape that the admin console pages read.
 *
 * The MonitoringAPI endpoints obtain their data from a running Openfire server, so this test serves equivalent
 * values from a stand-in resource registered next to the application's own classes.
 *
 * @author Matthew Vivian
 */
public class JerseyApplicationTest extends JerseyTest
{
    private static final ObjectMapper MAPPER = new ObjectMapper();

    @Path("test")
    @Produces(MediaType.APPLICATION_JSON)
    public static class StandInResource
    {
        @GET
        @Path("conversation")
        public Response conversation()
        {
            final ConversationInfo info = new ConversationInfo();
            info.setConversationID(42);
            info.setParticipant1("alice@example.org");
            info.setParticipant2("bob@example.org");
            info.setAllParticipants(new String[] { "alice@example.org", "bob@example.org" });
            info.setMessageCount(3);
            return Response.ok(info).build();
        }

        @GET
        @Path("stats")
        public Response stats()
        {
            final Map<String, Object> sessions = new HashMap<>();
            sessions.put("low", "1");
            sessions.put("high", "5");
            sessions.put("count", 2);
            final Map<String, Map> result = new HashMap<>();
            result.put("sessions", sessions);
            return Response.ok(result).build();
        }

        @GET
        @Path("progress")
        public Response progress()
        {
            return Response.ok(73).build();
        }
    }

    @Override
    protected Application configure()
    {
        return new ResourceConfig()
            .registerClasses(new JerseyApplication().getClasses())
            .register(StandInResource.class);
    }

    @Test
    public void testConversationInfoIsSerialisedAsJson() throws Exception
    {
        // Act
        final Response response = target("test/conversation").request(MediaType.APPLICATION_JSON).get();

        // Assert
        assertEquals("the conversation request must succeed", 200, response.getStatus());
        assertTrue("the conversation must be returned as JSON", response.getMediaType().isCompatible(MediaType.APPLICATION_JSON_TYPE));
        final JsonNode json = MAPPER.readTree(response.readEntity(String.class));
        assertEquals("the conversation ID must be serialised from its getter", 42, json.get("conversationID").asLong());
        assertEquals("the first participant must be serialised from its getter", "alice@example.org", json.get("participant1").asText());
        assertEquals("the second participant must be serialised from its getter", "bob@example.org", json.get("participant2").asText());
        assertEquals("all participants must be serialised as a JSON array", 2, json.get("allParticipants").size());
        assertEquals("the message count must be serialised as a number", 3, json.get("messageCount").asInt());
    }

    @Test
    public void testStatisticsMapIsSerialisedAsNestedJsonObjects() throws Exception
    {
        // Act
        final Response response = target("test/stats").request(MediaType.APPLICATION_JSON).get();

        // Assert
        assertEquals("the statistics request must succeed", 200, response.getStatus());
        final JsonNode sessions = MAPPER.readTree(response.readEntity(String.class)).get("sessions");
        assertEquals("stats-dashboard.jsp reads the low value from each statistic's object", "1", sessions.get("low").asText());
        assertEquals("stats-dashboard.jsp reads the high value from each statistic's object", "5", sessions.get("high").asText());
        assertEquals("stats-dashboard.jsp reads the current count from each statistic's object", 2, sessions.get("count").asInt());
    }

    @Test
    public void testBuildProgressIsSerialisedAsJsonNumber() throws Exception
    {
        // Act
        final Response response = target("test/progress").request(MediaType.APPLICATION_JSON).get();

        // Assert
        assertEquals("the build progress request must succeed", 200, response.getStatus());
        assertEquals("archiving-settings.jsp shows the response text as is, so the progress must be an unquoted number", "73", response.readEntity(String.class));
    }
}
