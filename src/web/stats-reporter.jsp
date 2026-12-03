<%@ page contentType="text/html; charset=UTF-8" %>
<%@ page import="org.jivesoftware.openfire.reporting.graph.GraphEngine" %>
<%@ page import="org.jivesoftware.openfire.reporting.stats.StatsViewer" %>
<%@ page import="org.jivesoftware.util.CookieUtils" %>
<%@ page import="org.jivesoftware.util.JiveGlobals"%>
<%@ page import="org.jivesoftware.util.ParamUtils"%>
<%@ page import="org.jivesoftware.util.StringUtils"%>
<%@ page import="org.jivesoftware.openfire.stats.Statistic"%>
<%@ page import="javax.servlet.http.Cookie"%>
<%@ page import="java.util.Arrays"%>
<%@ page import="java.util.Collections"%>
<%@ page import="java.util.Comparator"%>
<%@ page import="java.util.List"%>
<%@ page import="org.jivesoftware.openfire.plugin.MonitoringPlugin" %>
<%@ page import="org.jivesoftware.openfire.XMPPServer" %>
<%@ page import="org.jivesoftware.openfire.cluster.ClusterManager" %>
<%@ page import="org.jivesoftware.openfire.archive.MonitoringConstants" %>
<%@ taglib uri="http://java.sun.com/jsp/jstl/core" prefix="c" %>
<%@ taglib uri="http://java.sun.com/jsp/jstl/fmt" prefix="fmt" %>

<%
    List<String> statList = Arrays.asList(getStatsViewer().getAllHighLevelStatKeys());
    statList.sort(statisticComporator);

    String dateRangeType = ParamUtils.getParameter(request,"dateRangeType");
    String dateRangePreset = ParamUtils.getParameter(request,"dateRangePreset");
    String fromDateParam = ParamUtils.getParameter(request,"fromDate");
    String toDateParam = ParamUtils.getParameter(request,"toDate");

    String timePeriod = "last60minutes";
    Cookie timePeriodCookie = CookieUtils.getCookie(request, COOKIE_TIMEPERIOD);
    if (timePeriodCookie != null && GraphEngine.isValidTimePeriod(timePeriodCookie.getValue())) {
        String cookieValue = timePeriodCookie.getValue();
        if (cookieValue.startsWith("this") || cookieValue.startsWith("last")) {
            dateRangeType = "preset";
            dateRangePreset = cookieValue;
        }
        else {
            String[] dates = cookieValue.split("to");
            dateRangeType = "specific";
            if (dates.length == 2) {
                fromDateParam = dates[0];
                toDateParam = dates[1];
            }
        }
        timePeriod = cookieValue;
    }

    // Set parameter defaults
    if (dateRangeType == null) {
        dateRangeType = "preset";
    }

%>

<fmt:setLocale value="<%= JiveGlobals.getLocale().getLanguage() %>"/>

<html>
<head>
    <title><fmt:message key="allreports.title" /></title>
    <meta name="pageID" content="stats-reporter"/>
    <style type="text/css">
        .dateerror { font-weight: bold; color:red;}
        .dateerrorinput {background-color:red;}
        .datenormal { font-weight: normal; color:black;}
    </style>

    <script type="text/javascript">

        let datesAreValid = true;

        let stats = {};
        <%
        for (String statKey : statList) { %><% Statistic stat = getStatsViewer().getStatistic(statKey)[0]; %>
            stats["<%= statKey %>"] = {"name":"<%= stat.getName() %>","description":"<%= stat.getDescription() %>"};
        <% } %>

        let currentStat = '<%= STAT_DEFAULT %>';
        let currentTimePeriod = '<%= timePeriod %>';
        function viewStat(stat) {
            let timePeriod = '';
            let timePeriodName = '';
            if (document.getElementById('drt01').checked === true) {
                // get a preset value
                const drselect = document.getElementById('dateRangePreset');
                timePeriod = drselect[drselect.selectedIndex].value;
                timePeriodName = drselect[drselect.selectedIndex].text;
                datesAreValid = true;
            } else {
                // get a date range
                validateStartAndEndDate();
                if (datesAreValid) {
                    timePeriod = document.getElementById('fromDate').value + 'to' + document.getElementById('toDate').value;
                    timePeriodName = document.getElementById('fromDate').value + ' to ' + document.getElementById('toDate').value;
                } else {
                    return;
                }
            }

            if (datesAreValid && (stat != currentStat || timePeriod != currentTimePeriod)) {
                const viewElement = document.getElementById('viewer');
                const pdfViewElement = document.getElementById('pdfviewer');
                const pdfViewAllElement = document.getElementById('pdfviewerall');
                viewElement.style.display = "none";
                const i = new Image();
                i.onload = function() {
                    viewElement.src = i.src;
                    pdfViewElement.href = i.src + "&pdf=true";
                    pdfViewAllElement.href = i.src + "&pdf=all";
                    document.getElementById('graph-header').innerHTML = stats[stat].name + ': ' + timePeriodName;
                    document.getElementById('graph-description').innerHTML = '<b>' + stats[stat].name + '</b><br /><br />' +
                            stats[stat].description;
                    document.getElementById('viewer').style.display = 'block';
                    currentStat = stat;
                    currentTimePeriod = timePeriod;
                    createCookie("<%= COOKIE_TIMEPERIOD %>",currentTimePeriod,1000);
                }
                i.src = "graph?stat=" + stat + "&date=" + new Date().getTime() + '&timeperiod=' + timePeriod + '&width=500&height=250';
            }
        }


        function createCookie(name,value,days) {
            let expires
            if (days) {
                const date = new Date();
                date.setTime(date.getTime()+(days*24*60*60*1000));
                expires = "; expires="+date.toGMTString();
            }
            else {
                expires = "";
            }
            document.cookie = name+"="+value+expires+"; path=/";
        }

        function writeTimePeriod() {
            if (document.getElementById('drt01').checked === true) {
                const drselect = document.getElementById('dateRangePreset');
                document.write(drselect[drselect.selectedIndex].text);
            }
            else {
                // get a date range
                if (document.getElementById('fromDate').value !== '' && document.getElementById('toDate').value !== '') {
                    document.write(document.getElementById('fromDate').value + ' to ' + document.getElementById('toDate').value);
                }
            }
        }

        function checkPreset() {
            document.statsForm.dateRangeType[0].checked=true;
            document.statsForm.dateRangePreset.disabled = false;
            document.statsForm.fromDate.disabled = true;
            document.statsForm.toDate.disabled = true;
            viewStat(currentStat);
        }

        function checkSpecific() {
            document.statsForm.dateRangeType[1].checked=true
            document.statsForm.fromDate.disabled = false;
            document.statsForm.toDate.disabled = false;
            document.statsForm.dateRangePreset.disabled = true;
            viewStat(currentStat);
        }

        function validateStartAndEndDate() {
            if (document.getElementById('fromDate').value !== '' && document.getElementById('toDate').value !== '') {
                const fromDate = document.getElementById('fromDate').value;
                const toDate = document.getElementById('toDate').value;

                if (!isValidDate(fromDate)) {
                    document.getElementById('fromDateTitle').className = 'dateerror';
                    document.getElementById('fromDate').className = 'dateerrorinput';
                    datesAreValid = false;
                    return;
                }

                if (!isValidDate(toDate)) {
                    document.getElementById('toDateTitle').className = 'dateerror';
                    document.getElementById('toDate').className = 'dateerrorinput';
                    datesAreValid = false;
                    return;
                }

                if (!isValidCombination(fromDate, toDate)) {
                    document.getElementById('toDateTitle').className = 'dateerror';
                    document.getElementById('fromDateTitle').className = 'dateerror';
                    document.getElementById('toDate').className = 'dateerrorinput';
                    document.getElementById('fromDate').className = 'dateerrorinput';
                    datesAreValid = false;
                    return;
                }

                datesAreValid = true;
                document.getElementById('toDate').className = '';
                document.getElementById('fromDate').className = '';
                document.getElementById('toDateTitle').className = 'datenormal';
                document.getElementById('fromDateTitle').className = 'datenormal';
            }
            else {
                datesAreValid = false;
            }
        }

        function isValidCombination(startdate, enddate) {
            if (!getDate(startdate) || !getDate(enddate)) {
                return false;
            }
            else {
                return getDate(startdate) < getDate(enddate);
            }
        }

        function getDate(datestring) {
            if (datestring.indexOf('/')  !== -1) {
                dateSplit = datestring.split('/');
            } else {
                dateSplit = datestring.split('-');
            }

            if (dateSplit.length < 3) {
                return false;
            }

            let monthLength = [31,28,31,30,31,30,31,31,30,31,30,31];
            let day = parseInt(datestring.indexOf('/') !== -1 ? dateSplit[1] : dateSplit[2]);
            let month = parseInt(datestring.indexOf('/') !== -1 ? dateSplit[0] : dateSplit[1]);
            let year = parseInt(datestring.indexOf('/') !== -1 ? dateSplit[2] : dateSplit[0]);

            if (!day || !month || !year)
                return false;

            if (datestring.indexOf('/') !== -1) {
                year = year + 2000;
            }

            if (year/4 == parseInt(year/4)) {
                monthLength[1] = 29;
            }

            if (day > monthLength[month-1]) {
                return false;
            }

            monthLength[1] = 28;

            let now = new Date();
            now = now.getTime(); //NN3

            let dateToCheck = new Date();
            dateToCheck.setYear(year);
            dateToCheck.setMonth(month-1);
            dateToCheck.setDate(day);
            let checkDate = dateToCheck.getTime();
            if (now < checkDate) {
                return false;
            }
            else {
                return checkDate;
            }
        }

        function isValidDate(datestring) {
            let d = getDate(datestring);
            if (!d) {
                return false;
            }
            else {
                let now = new Date();
                now = now.getTime(); //NN3
                return now >= d;
            }
        }
    </script>
    <style type="text/css">
        @import "style/style.css";
    </style>
</head>

<body>

<% if (!ClusterManager.findRemotePluginsWithDifferentVersion(MonitoringConstants.PLUGIN_NAME).isEmpty()) { %>
<div class="warning">
    <fmt:message key="warning.clustering.versions">
        <fmt:param value="<a href='/system-clustering.jsp'>" />
        <fmt:param value="</a>" />
    </fmt:message>
</div>
<br/>
<% } %>

<table cellpadding="0" cellspacing="0" border="0" width="753">
<tr>
    <td width="180" valign="top">
        <table cellpadding="0" cellspacing="0" border="0" width="180" class="jive-table">
        <thead>
        <tr>
            <th>
                <fmt:message key="allreports.daterange" />
            </th>
        </tr>
        </thead>
        <tr style="border-bottom: none"><form action="" id="statsForm" name="statsForm">
            <td colspan="2" valign="top" width="180">
                <table>
                    <tr>
                        <td width="1%" valign="top">
                            <input type="radio" name="dateRangeType" value="preset" id="drt01"
                             onclick="checkPreset();"
                             <%= ("preset".equals(dateRangeType) ? "checked" : "") %>>
                        </td>
                        <td width="99%" valign="top">
                            <label for="drt01"><fmt:message key="allreports.daterange.preset" /></label></td>
                    </tr>
                    <tr>
                        <td colspan="2" align="right">
                            <select size="1" name="dateRangePreset" id="dateRangePreset" onchange="checkPreset();">
                                <option value="last60minutes"
                                        <%= ("last60minutes".equals(dateRangePreset) ? "selected" : "") %>
                                    ><fmt:message key="allreports.daterange.preset.last60minutes" /> </option>
                                <option value="last24hours"
                                        <%= ("last24hours".equals(dateRangePreset) ? "selected" : "") %>
                                    ><fmt:message key="allreports.daterange.preset.last24hours" /> </option>
                                <option value="thisweek"
                                        <%= ("thisweek".equals(dateRangePreset) ? "selected" : "") %>
                                    ><fmt:message key="allreports.daterange.preset.thisweek" /> </option>
                                <option value="last7days"
                                        <%= ("last7days".equals(dateRangePreset) ? "selected" : "") %>
                                    ><fmt:message key="allreports.daterange.preset.last7days" /> </option>
                                <option value="lastweek"
                                        <%= ("lastweek".equals(dateRangePreset) ? "selected" : "") %>
                                    ><fmt:message key="allreports.daterange.preset.lastweek" /> </option>
                                <option value="thismonth"
                                        <%= ("thismonth".equals(dateRangePreset) ? "selected" : "") %>
                                    ><fmt:message key="allreports.daterange.preset.thismonth" /> </option>
                                <option value="lastmonth"
                                        <%= ("lastmonth".equals(dateRangePreset) ? "selected" : "") %>
                                    ><fmt:message key="allreports.daterange.preset.lastmonth" /> </option>
                                <option value="last3months"
                                        <%= ("last3months".equals(dateRangePreset) ? "selected" : "") %>
                                    ><fmt:message key="allreports.daterange.preset.last3months" /> </option>
                            </select>
                        </td>
                    </tr>
                    <tr valign="top">
                        <td width="1%" valign="top">
                            <input type="radio" name="dateRangeType" value="specific" id="drt02"
                             onclick="checkSpecific();"
                             <%= ("specific".equals(dateRangeType) ? "checked" : "") %>>
                        </td>
                        <td width="99%"><label for="drt02"><fmt:message key="allreports.daterange.specific" /></label></td>
                    </tr>
                    <tr valign="top">
                        <td colspan="2" align="right">
                            <table border="0" cellspacing="0" cellpadding="0">
                            <tr>
                                <td align="right" id="fromDateTitle" class="datenormal">
                                    <fmt:message key="allreports.daterange.specific.startdate" />
                                </td>
                                <td>
                                    <input type="date" size="10" name="fromDate" id="fromDate" maxlength="10"
                                     onclick="checkSpecific();"
                                     onchange="viewStat(currentStat);"
                                     <%= ("specific".equals(dateRangeType) ? "" : "disabled") %>
                                     value="<%= (fromDateParam != null ? StringUtils.escapeForXML(fromDateParam) : "") %>"
                                     >
                                </td>
                            </tr>
                            <tr>
                                <td align="right" id="toDateTitle" class="datenormal">
                                    <fmt:message key="allreports.daterange.specific.enddate" />
                                </td>
                                <td>
                                    <input type="date" size="10" name="toDate" id="toDate" maxlength="10"
                                     onclick="checkSpecific();"
                                     onchange="viewStat(currentStat);"
                                     <%= ("specific".equals(dateRangeType) ? "" : "disabled") %>
                                     value="<%= (toDateParam != null ? StringUtils.escapeForXML(toDateParam) : "") %>">
                                </td>
                            </tr>
                            </table>
                        </td>
                    </tr>
                </table>
            </td>
        </form></tr>
        </table>
        <br />
        <table cellpadding="0" cellspacing="0" border="0" width="180" class="jive-table"
               style="border-bottom: 1px solid #bbb;">
        <thead>
        <tr>
            <th>
                <fmt:message key="allreports.selectreport" />
            </th>
        </tr>
        </thead>
        <tbody>
        <% for (String stat : statList) { %>
        <tr
            id="statDetail<%= stat %>"
            <% if (stat.equalsIgnoreCase(STAT_DEFAULT)) { %>
                class="allreports_report_selected"
            <% }
               else { %>
                class="allreports_report_default"
            <% } %>
            >
            <td valign="top"
                onclick="viewStat('<%= stat %>');toggleSelected('<%= stat %>'); return false;"
                onmouseover="toggleMouseOver('<%= stat %>');"
                onmouseout="toggleMouseOver('<%= stat %>');">
                <%= getStatsViewer().getStatistic(stat)[0].getName()%>
            </td>
        </tr>
        <% } %>

        <script type="text/javascript">
            var selectedStat = '<%= STAT_DEFAULT %>';
            function toggleSelected(statname) {
                document.getElementById('statDetail' + selectedStat).className = 'allreports_report_default';
                document.getElementById('statDetail' + statname).className = 'allreports_report_selected';
                selectedStat = statname;
            }
            function toggleMouseOver(statname) {
                if (statname != selectedStat) {
                    if (document.getElementById('statDetail' + statname).className == 'allreports_report_hover') {
                        document.getElementById('statDetail' + statname).className = 'allreports_report_default';
                    }
                    else {
                        document.getElementById('statDetail' + statname).className = 'allreports_report_hover';
                    }
                }
            }

        </script>

        </tbody>
        </table>

        <br />
        <table cellpadding="0" cellspacing="0" border="0" width="180" class="jive-table">
        <thead>
        <tr>
            <th style="border-bottom:none">
                <table cellspacing='0' cellpadding='0' border='0' align="center" style="padding:0px;border-bottom:none">
                <tr>
                    <td colspan="2" style="padding:0px;border-bottom:none; font-size: 12px;">
                        <b><fmt:message key="allreports.download.allreports" /></b>
                    </td>
                    <td style="padding:0px;border-bottom:none"><img
                            src="images/blank.gif" alt="" border="0" height="1" width="1" /></td>
                </tr>
                </table>
            </th>
        </tr>
        <tr>
            <th style="border-bottom : 1px #ccc solid;">
                <table cellspacing='0' cellpadding='0' border='0' align="center" style="padding:0px;border-bottom:none">
                <tr>
                    <td style="padding:0px;border-bottom:none; font-size: 12px;"><img
                            src="images/icon_pdf.gif"
                            alt="<fmt:message key="allreports.download.allreports.pdf.format" />" border="0" /></td>
                    <td style="padding:0px;border-bottom:none; font-size: 12px;">&nbsp;
                        <a target="_blank" href="graph?stat=<%= STAT_DEFAULT %>&timeperiod=<%= timePeriod %>&pdf=all"
                           id="pdfviewerall"><fmt:message key="allreports.download.allreports.pdf" /></a></td>
                </tr>
                </table>
            </th>
        </thead>
        </table>


    </td>
    <td width="20">&nbsp;</td>
    <td valign="top" width="553">
        <table cellpadding="0" cellspacing="0" border="0" width="553" class="jive-table">
        <thead>
        <tr>
            <th width="70%" id="graph-header">
                <%= getStatsViewer().getStatistic(STAT_DEFAULT)[0].getName() %>:
                <script type="text/javascript">writeTimePeriod();</script>
            </th>
            <th style="text-align:right; border-bottom : 1px #ccc solid; padding:0px;" nowrap>
                <table cellspacing='0' cellpadding='0' border='0' align="right" style="padding:0px;border-bottom:none;">
                <tr>
                    <td style="padding:0px;border-bottom:none;font-size: 11px;" nowrap>
                        <fmt:message key="allreports.download.singlereport" />&nbsp;&nbsp;</td>
                    <td style="padding:0px;border-bottom:none;"><img
                            src="images/icon_pdf.gif" alt="PDF Format" border="0" /></td>
                    <td style="padding:0px;border-bottom:none;font-size: 11px;">&nbsp;
                        <a target="_blank" href="graph?stat=<%= STAT_DEFAULT %>&timeperiod=<%= timePeriod %>&pdf=true"
                           id="pdfviewer"><fmt:message key="allreports.download.singlereport.pdf" /></a></td>
                    <td style="padding:0px;border-bottom:none;"><img
                            src="images/blank.gif" alt="" border="0" height="1" width="8" /></td>
                </tr>
                </table>
            </th>
        </tr>
        </thead>
        <tr>
            <td colspan="2" style="padding:0px; border-bottom:0px"><img src="/images/blank.gif" alt="" border="0" height="1" width="500" /></td>
        </tr>
        <tr>
            <td colspan="2">
                <table class="noclass">
                <tr>
                    <td><img src="/images/blank.gif" alt="" border="0" height="280" width="1" /></td>
                    <td><img id="viewer" src="graph?stat=<%= STAT_DEFAULT %>&timeperiod=<%= timePeriod %>&width=500&height=250" border="0" /></td>
                </tr>

                <!-- <tr>
                    <td colspan="2">
                        <div id="graph-description_NEW" style="padding: 10px 10px 20px 15px;">
                            <%= getStatsViewer().getStatistic(STAT_DEFAULT)[0].getDescription() %>
                        </div>
                    </td>
                </tr> -->

                </table>
            </td>
        </tr>
        </table>
        <br />

        <table cellpadding="0" cellspacing="0" border="0" width="553" class="jive-table">
        <thead>
        <tr>
            <th style="border-bottom : 1px #ccc solid">
                <fmt:message key="allreports.reportinformation" />
            </th>
        </tr>
        </thead>
        <tr>
            <td align="left" id="graph-description">
                <b><%= getStatsViewer().getStatistic(STAT_DEFAULT)[0].getName() %></b><br /><br />

                <%= getStatsViewer().getStatistic(STAT_DEFAULT)[0].getDescription() %>
            </td>
        </tr>
        </table>
    </td>
</tr>
</table>
<br>

</body>
</html>

<%!
    private StatsViewer statsViewer;

    public static final String STAT_DEFAULT = "sessions";
    public static final String COOKIE_TIMEPERIOD = "openfire-reporting-timeperiod";
    public StatsViewer getStatsViewer() {
        if (statsViewer == null) {
            MonitoringPlugin plugin = (MonitoringPlugin) XMPPServer.getInstance().getPluginManager().getPluginByName(MonitoringConstants.PLUGIN_NAME).get();
            statsViewer = plugin.getStatsViewer();
        }
        return statsViewer;
    }
    /**
     * Sorts Statistics by Name.
     */
    final Comparator<String> statisticComporator = new Comparator<String>() {
        public int compare(String stat1, String stat2) {
            String statName1 = getStatsViewer().getStatistic(stat1)[0].getName();
            String statName2 = getStatsViewer().getStatistic(stat2)[0].getName();

            return statName1.toLowerCase().compareTo(statName2.toLowerCase());
        }
    };
%>
