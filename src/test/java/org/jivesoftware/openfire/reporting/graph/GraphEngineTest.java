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
package org.jivesoftware.openfire.reporting.graph;

import org.junit.Test;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/**
 * Unit tests for {@link GraphEngine#isValidTimePeriod(String)}.
 *
 * @author Matthew Vivian
 */
public class GraphEngineTest
{
    @Test
    public void testNamedPeriodsAreValid()
    {
        for (final String period : new String[] { "last60minutes", "last24hours", "last7days", "thisweek", "lastweek", "thismonth", "lastmonth", "last3months" }) {
            assertTrue("the named period '" + period + "' that the statistics pages offer must be accepted", GraphEngine.isValidTimePeriod(period));
        }
    }

    @Test
    public void testDateRangesAreValid()
    {
        assertTrue("a range of two ISO dates must be accepted", GraphEngine.isValidTimePeriod("2026-01-01to2026-01-31"));
        assertTrue("a range in the format of the old date picker, which is still parsed, must be accepted", GraphEngine.isValidTimePeriod("01/01/26to01/31/26"));
    }

    @Test
    public void testMissingValueIsInvalid()
    {
        assertFalse("a missing value must be rejected", GraphEngine.isValidTimePeriod(null));
        assertFalse("an empty value must be rejected", GraphEngine.isValidTimePeriod(""));
    }

    @Test
    public void testUnknownNameIsInvalid()
    {
        assertFalse("a name that is not one of the offered periods must be rejected", GraphEngine.isValidTimePeriod("lastcentury"));
        assertFalse("names are matched exactly, as the pages compare them", GraphEngine.isValidTimePeriod("Last60Minutes"));
    }

    @Test
    public void testValueThatCouldLeaveAScriptStringIsInvalid()
    {
        assertFalse("a named period followed by script must be rejected", GraphEngine.isValidTimePeriod("last60minutes';alert(1);//"));
        assertFalse("a date range followed by markup must be rejected", GraphEngine.isValidTimePeriod("2026-01-01to2026-01-31\"><script>alert(1)</script>"));
        assertFalse("a range whose ends are not dates must be rejected", GraphEngine.isValidTimePeriod("x'to'y"));
    }

    @Test
    public void testMalformedRangeIsInvalid()
    {
        assertFalse("a single date is not a range", GraphEngine.isValidTimePeriod("2026-01-01"));
        assertFalse("a range without a start must be rejected", GraphEngine.isValidTimePeriod("to2026-01-31"));
        assertFalse("a range without an end must be rejected", GraphEngine.isValidTimePeriod("2026-01-01to"));
        assertFalse("a range with three dates must be rejected", GraphEngine.isValidTimePeriod("2026-01-01to2026-01-31to2026-02-28"));
    }
}
