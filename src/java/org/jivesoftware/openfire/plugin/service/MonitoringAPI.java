package org.jivesoftware.openfire.plugin.service;

import javax.ws.rs.GET;
import javax.ws.rs.Path;
import javax.ws.rs.PathParam;
import javax.ws.rs.Produces;
import javax.ws.rs.QueryParam;
import javax.ws.rs.core.Context;
import javax.ws.rs.core.MediaType;
import javax.ws.rs.core.Response;

import javax.servlet.http.HttpServletRequest;

import org.jivesoftware.openfire.archive.ConversationUtils;
import org.jivesoftware.openfire.reporting.stats.StatsAction;

@Path("monitoring/api")
@Produces(MediaType.APPLICATION_JSON)
public class MonitoringAPI {
    
    private StatsAction statsAction = new StatsAction();
    
    private ConversationUtils conversationUtils = new ConversationUtils();

    @GET
    @Path("/stats/updated")
    public Response getUpdated(@QueryParam("timePeriod") String timePeriod) {
        return Response.ok(statsAction.getUpdatedStats(timePeriod)).build();
    }
    
    @GET
    @Path("/conversations/{conversationId}")
    public Response getInfo(@PathParam("conversationId") long conversationID) {
        return Response.ok(conversationUtils.getConversationInfo(conversationID, true)).build();
    }
    
    @GET
    @Path("/conversations")
    public Response getConversations() {
        return Response.ok(conversationUtils.getConversations(true)).build();
    }
    
    @GET
    @Path("/buildprogress")
    public Response getBuildProgress(@Context HttpServletRequest request) {
        final Response.ResponseBuilder builder = Response.ok(conversationUtils.getBuildProgress());
        // The plugin dispatcher replaces the session CSRF token on every request to this plugin, including this poll from the
        // archive settings page. Hand the current token back so that the page's forms keep working while it polls.
        final Object csrf = request.getAttribute("csrf");
        if (csrf != null) {
            builder.header("X-CSRF-Token", csrf);
        }
        return builder.build();
    }
}
