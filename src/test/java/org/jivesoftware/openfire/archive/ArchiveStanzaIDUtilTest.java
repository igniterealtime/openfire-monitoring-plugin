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
package org.jivesoftware.openfire.archive;

import org.dom4j.Document;
import org.dom4j.DocumentHelper;
import org.dom4j.Element;
import org.dom4j.QName;
import org.jivesoftware.openfire.XMPPServer;
import org.jivesoftware.openfire.container.PluginManager;
import org.jivesoftware.openfire.stanzaid.StanzaIDUtil;
import org.junit.AfterClass;
import org.junit.BeforeClass;
import org.junit.Test;
import org.xmpp.packet.JID;
import org.xmpp.packet.Message;

import java.util.List;
import java.util.Optional;
import java.util.function.Predicate;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Verifies the implementation of {@link ArchiveStanzaIDUtil}, which adds XEP-0359 'Unique and Stable Stanza IDs' to
 * one-to-one messages that are stored in the archive.
 */
public class ArchiveStanzaIDUtilTest {

    /**
     * The domain that, in the context of these tests, is served by the local server. Every account on this domain is
     * assumed to be a local user (which is the only kind of entity for which this implementation generates
     * identifiers).
     */
    private static final String LOCAL_DOMAIN = "local.example";

    /**
     * Substitute for the implementation that, at runtime, determines if an entity is an account that is registered
     * with the local server (which requires a running server instance).
     */
    private static final Predicate<JID> IS_LOCAL_USER = jid -> jid != null && jid.getNode() != null && LOCAL_DOMAIN.equals(jid.getDomain());

    private static final JID ROMEO = new JID("romeo@" + LOCAL_DOMAIN + "/orchard");
    private static final JID JULIET = new JID("juliet@" + LOCAL_DOMAIN + "/balcony");
    private static final JID BASTANIO = new JID("bastanio@remote.example/home");
    private static final JID ROOM = new JID("room@conference." + LOCAL_DOMAIN);

    private static Message parse(final String xml) throws Exception {
        final Document document = DocumentHelper.parseText(xml);
        return new Message(document.getRootElement());
    }

    private static List<Element> getStanzaIdElements(final Message message) {
        return message.getElement().elements(QName.get("stanza-id", "urn:xmpp:sid:0"));
    }

    private static Message newMessage(final JID from, final JID to) {
        final Message message = new Message();
        message.setFrom(from);
        message.setTo(to);
        message.setType(Message.Type.chat);
        message.setBody("Hello!");
        return message;
    }

    private static Element addStanzaId(final Message message, final String id, final String by) {
        final Element element = message.getElement().addElement(QName.get("stanza-id", "urn:xmpp:sid:0"));
        element.addAttribute("id", id);
        element.addAttribute("by", by);
        return element;
    }

    /**
     * Installs a stand-in server before {@link ArchiveStanzaIDUtil} is loaded. Its settings belong to this plugin, and
     * creating such a setting looks up the plugin through the server.
     */
    @BeforeClass
    public static void setUpServer() {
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
    public static void tearDownServer() {
        XMPPServer.setInstance(null);
    }

    /**
     * Asserts that the stanza that is delivered to a local recipient contains a stanza-id for the archive of that
     * recipient (which allows the recipient to correlate the message with the message in its archive).
     */
    @Test
    public void testStampsRoutedStanzaForLocalRecipient() {
        // Setup test fixture.
        final Message input = newMessage(ROMEO, JULIET);

        // Execute system under test.
        final String id = ArchiveStanzaIDUtil.addStanzaIDToRoutedStanza(input, JULIET, IS_LOCAL_USER);

        // Verify results.
        assertNotNull(id);
        assertEquals(1, getStanzaIdElements(input).size());
        assertEquals(id, StanzaIDUtil.findFirstUniqueAndStableStanzaID(input, JULIET.toBareJID()));
    }

    /**
     * Asserts that the stanza that is delivered to a local recipient does not contain a stanza-id for the archive of
     * the sender (a user should not learn the identifier that is used in the archive of another user).
     */
    @Test
    public void testRoutedStanzaDoesNotContainIdOfSender() {
        // Setup test fixture.
        final Message input = newMessage(ROMEO, JULIET);

        // Execute system under test.
        ArchiveStanzaIDUtil.addStanzaIDToRoutedStanza(input, JULIET, IS_LOCAL_USER);

        // Verify results.
        assertNull(StanzaIDUtil.findFirstUniqueAndStableStanzaID(input, ROMEO.toBareJID()));
    }

    /**
     * Asserts that no stanza-id is added to a stanza that is routed to an entity that is not a local user (this
     * implementation has no authority to generate identifiers on behalf of such an entity).
     */
    @Test
    public void testDoesNotStampRoutedStanzaForRemoteRecipient() {
        // Setup test fixture.
        final Message input = newMessage(ROMEO, BASTANIO);

        // Execute system under test.
        final String id = ArchiveStanzaIDUtil.addStanzaIDToRoutedStanza(input, BASTANIO, IS_LOCAL_USER);

        // Verify results.
        assertNull(id);
        assertTrue(getStanzaIdElements(input).isEmpty());
    }

    /**
     * Asserts that a (spoofed) stanza-id that claims to be generated by a local user is removed from a stanza that is
     * being routed, while identifiers of other entities (such as a chat room, or a remote server) are retained.
     */
    @Test
    public void testRemovesSpoofedStanzaIdsOfLocalUsersFromRoutedStanza() {
        // Setup test fixture.
        final Message input = newMessage(ROMEO, JULIET);
        addStanzaId(input, "spoofed-recipient-id", JULIET.toBareJID());
        addStanzaId(input, "spoofed-sender-id", ROMEO.toBareJID());
        addStanzaId(input, "remote-id", "remote.example");

        // Execute system under test.
        final String id = ArchiveStanzaIDUtil.addStanzaIDToRoutedStanza(input, JULIET, IS_LOCAL_USER);

        // Verify results.
        assertEquals(2, getStanzaIdElements(input).size());
        assertEquals(id, StanzaIDUtil.findFirstUniqueAndStableStanzaID(input, JULIET.toBareJID()));
        assertNotEquals("spoofed-recipient-id", id);
        assertNull(StanzaIDUtil.findFirstUniqueAndStableStanzaID(input, ROMEO.toBareJID()));
        assertEquals("remote-id", StanzaIDUtil.findFirstUniqueAndStableStanzaID(input, "remote.example"));
    }

    /**
     * Asserts that the archived representation of a stanza contains a stanza-id for each of the participants of a
     * one-to-one conversation (as a one-to-one message is stored only once, but is part of the archive of both
     * participants), reusing the identifier that was added to the stanza before it was routed.
     */
    @Test
    public void testAddsStanzaIdForEachLocalArchiveOwner() throws Exception {
        // Setup test fixture.
        final Message input = newMessage(ROMEO, JULIET);
        final String routedId = ArchiveStanzaIDUtil.addStanzaIDToRoutedStanza(input, JULIET, IS_LOCAL_USER);

        // Execute system under test.
        final Message result = parse(ArchiveStanzaIDUtil.getArchivableStanzaXml(input, IS_LOCAL_USER, ROMEO, JULIET));

        // Verify results.
        assertEquals(2, getStanzaIdElements(result).size());
        assertEquals(routedId, StanzaIDUtil.findFirstUniqueAndStableStanzaID(result, JULIET.toBareJID()));
        assertNotNull(StanzaIDUtil.findFirstUniqueAndStableStanzaID(result, ROMEO.toBareJID()));
    }

    /**
     * Asserts that the same identifier value is used for each archive owner (which allows the value that a participant
     * received to be used to address the message in the archive of that participant, without any participant learning a
     * value that is used by another participant).
     */
    @Test
    public void testUsesSameIdForEachArchiveOwner() throws Exception {
        // Setup test fixture.
        final Message input = newMessage(ROMEO, JULIET);
        final String routedId = ArchiveStanzaIDUtil.addStanzaIDToRoutedStanza(input, JULIET, IS_LOCAL_USER);

        // Execute system under test.
        final Message result = parse(ArchiveStanzaIDUtil.getArchivableStanzaXml(input, IS_LOCAL_USER, ROMEO, JULIET));

        // Verify results.
        assertEquals(routedId, StanzaIDUtil.findFirstUniqueAndStableStanzaID(result, ROMEO.toBareJID()));
        assertEquals(routedId, StanzaIDUtil.findFirstUniqueAndStableStanzaID(result, JULIET.toBareJID()));
    }

    /**
     * Asserts that the archived representation of a stanza that is addressed to a remote entity contains a stanza-id
     * for the local sender only.
     */
    @Test
    public void testDoesNotAddStanzaIdForRemoteArchiveOwner() throws Exception {
        // Setup test fixture.
        final Message input = newMessage(ROMEO, BASTANIO);

        // Execute system under test.
        final Message result = parse(ArchiveStanzaIDUtil.getArchivableStanzaXml(input, IS_LOCAL_USER, ROMEO, BASTANIO));

        // Verify results.
        assertEquals(1, getStanzaIdElements(result).size());
        assertNotNull(StanzaIDUtil.findFirstUniqueAndStableStanzaID(result, ROMEO.toBareJID()));
        assertNull(StanzaIDUtil.findFirstUniqueAndStableStanzaID(result, BASTANIO.toBareJID()));
    }

    /**
     * Asserts that the 'by' attribute of the added elements refers to the bare JID of the archive owner (which is the
     * value that the archive implementation uses when it looks up messages by their stanza-id).
     */
    @Test
    public void testUsesBareJidsAsByValue() throws Exception {
        // Setup test fixture.
        final Message input = newMessage(ROMEO, JULIET);

        // Execute system under test.
        final Message result = parse(ArchiveStanzaIDUtil.getArchivableStanzaXml(input, IS_LOCAL_USER, ROMEO, JULIET));

        // Verify results.
        for (final Element stanzaId : getStanzaIdElements(result)) {
            final String by = stanzaId.attributeValue("by");
            assertTrue("Unexpected 'by' value: " + by, ROMEO.toBareJID().equals(by) || JULIET.toBareJID().equals(by));
        }
    }

    /**
     * Asserts that the stanza that is being routed is not modified when the archived representation is created.
     */
    @Test
    public void testDoesNotModifyOriginalStanza() {
        // Setup test fixture.
        final Message input = newMessage(ROMEO, JULIET);
        final String before = input.toXML();

        // Execute system under test.
        ArchiveStanzaIDUtil.getArchivableStanzaXml(input, IS_LOCAL_USER, ROMEO, JULIET);

        // Verify results.
        assertEquals(before, input.toXML());
        assertTrue(getStanzaIdElements(input).isEmpty());
    }

    /**
     * Asserts that only one stanza-id is added when both archive owners are the same entity (a user can send a message
     * to itself).
     */
    @Test
    public void testDeduplicatesArchiveOwners() throws Exception {
        // Setup test fixture.
        final JID otherResource = new JID(ROMEO.toBareJID() + "/other");
        final Message input = newMessage(ROMEO, otherResource);

        // Execute system under test.
        final Message result = parse(ArchiveStanzaIDUtil.getArchivableStanzaXml(input, IS_LOCAL_USER, ROMEO, otherResource));

        // Verify results.
        assertEquals(1, getStanzaIdElements(result).size());
        assertNotNull(StanzaIDUtil.findFirstUniqueAndStableStanzaID(result, ROMEO.toBareJID()));
    }

    /**
     * Asserts that a stanza-id that was provided by another entity (such as the one that a MUC service adds to a
     * private message that is exchanged in a chat room) is retained in the archived representation.
     */
    @Test
    public void testRetainsStanzaIdOfOtherEntity() throws Exception {
        // Setup test fixture.
        final Message input = newMessage(ROMEO, JULIET);
        addStanzaId(input, "room-provided-id", ROOM.toBareJID());

        // Execute system under test.
        final Message result = parse(ArchiveStanzaIDUtil.getArchivableStanzaXml(input, IS_LOCAL_USER, ROMEO, JULIET));

        // Verify results.
        assertEquals(3, getStanzaIdElements(result).size());
        assertEquals("room-provided-id", StanzaIDUtil.findFirstUniqueAndStableStanzaID(result, ROOM.toBareJID()));
    }

    /**
     * Asserts that a stanza is archived as-is when no archive owners are provided.
     */
    @Test
    public void testWithoutArchiveOwners() throws Exception {
        // Setup test fixture.
        final Message input = newMessage(ROMEO, JULIET);

        // Execute system under test.
        final Message result = parse(ArchiveStanzaIDUtil.getArchivableStanzaXml(input, IS_LOCAL_USER));

        // Verify results.
        assertTrue(getStanzaIdElements(result).isEmpty());
        assertNull(StanzaIDUtil.findFirstUniqueAndStableStanzaID(result, ROMEO.toBareJID()));
    }

    /**
     * Asserts that a message that is retrieved from the archive of one user does not contain the identifier that is
     * used in the archive of the other user.
     */
    @Test
    public void testFilterRemovesStanzaIdOfOtherLocalUser() throws Exception {
        // Setup test fixture.
        final Message input = newMessage(ROMEO, JULIET);
        ArchiveStanzaIDUtil.addStanzaIDToRoutedStanza(input, JULIET, IS_LOCAL_USER);
        final Message archived = parse(ArchiveStanzaIDUtil.getArchivableStanzaXml(input, IS_LOCAL_USER, ROMEO, JULIET));
        final String romeosId = StanzaIDUtil.findFirstUniqueAndStableStanzaID(archived, ROMEO.toBareJID());

        // Execute system under test.
        ArchiveStanzaIDUtil.filterForArchiveOwner(archived.getElement(), ROMEO.asBareJID(), IS_LOCAL_USER);

        // Verify results.
        assertEquals(1, getStanzaIdElements(archived).size());
        assertEquals(romeosId, StanzaIDUtil.findFirstUniqueAndStableStanzaID(archived, ROMEO.toBareJID()));
        assertNull(StanzaIDUtil.findFirstUniqueAndStableStanzaID(archived, JULIET.toBareJID()));
    }

    /**
     * Asserts that identifiers that were generated by entities that are not local users (such as a chat room, or a
     * remote server) are retained when a message is retrieved from an archive.
     */
    @Test
    public void testFilterRetainsStanzaIdsOfNonLocalUsers() {
        // Setup test fixture.
        final Message input = newMessage(ROMEO, JULIET);
        addStanzaId(input, "room-provided-id", ROOM.toBareJID());
        addStanzaId(input, "remote-id", "remote.example");

        // Execute system under test.
        ArchiveStanzaIDUtil.filterForArchiveOwner(input.getElement(), ROMEO.asBareJID(), IS_LOCAL_USER);

        // Verify results.
        assertEquals(2, getStanzaIdElements(input).size());
        assertEquals("room-provided-id", StanzaIDUtil.findFirstUniqueAndStableStanzaID(input, ROOM.toBareJID()));
        assertEquals("remote-id", StanzaIDUtil.findFirstUniqueAndStableStanzaID(input, "remote.example"));
    }

    /**
     * Asserts that the Message Carbons 'sent' copy that is delivered to the other resources of the sender of a stanza
     * contains the identifier that is used in the archive of that sender, instead of the identifier that is attributed
     * to the recipient of that stanza.
     */
    @Test
    public void testAdjustAttributesStanzaIdToSenderInSentCarbon() throws Exception {
        // Setup test fixture.
        final Message routed = newMessage(ROMEO, JULIET);
        ArchiveStanzaIDUtil.addStanzaIDToRoutedStanza(routed, JULIET, IS_LOCAL_USER);
        final String archivedId = StanzaIDUtil.findFirstUniqueAndStableStanzaID(
            parse(ArchiveStanzaIDUtil.getArchivableStanzaXml(routed, IS_LOCAL_USER, ROMEO, JULIET)), ROMEO.toBareJID());
        final JID otherResource = new JID(ROMEO.toBareJID() + "/other");
        final Message carbon = newSentCarbon(routed, otherResource);

        // Execute system under test.
        final boolean result = ArchiveStanzaIDUtil.adjustForRecipient(carbon, otherResource, IS_LOCAL_USER);

        // Verify results.
        assertTrue(result);
        assertEquals(1, getForwardedStanzaIdElements(carbon).size());
        assertNull(StanzaIDUtil.findFirstUniqueAndStableStanzaID(getForwardedStanza(carbon), JULIET.toBareJID()));
        assertEquals(archivedId, StanzaIDUtil.findFirstUniqueAndStableStanzaID(getForwardedStanza(carbon), ROMEO.toBareJID()));
    }

    /**
     * Asserts that the identifier that is attributed to a local user is removed from a stanza that is forwarded to an
     * entity that is not a participant of the conversation that the forwarded stanza is part of.
     */
    @Test
    public void testAdjustRemovesStanzaIdFromStanzaForwardedToOtherEntity() {
        // Setup test fixture.
        final Message routed = newMessage(ROMEO, JULIET);
        ArchiveStanzaIDUtil.addStanzaIDToRoutedStanza(routed, JULIET, IS_LOCAL_USER);
        final JID thirdParty = new JID("mercutio@" + LOCAL_DOMAIN + "/street");
        final Message forwarding = newSentCarbon(routed, thirdParty);

        // Execute system under test.
        final boolean result = ArchiveStanzaIDUtil.adjustForRecipient(forwarding, thirdParty, IS_LOCAL_USER);

        // Verify results.
        assertTrue(result);
        assertTrue(getForwardedStanzaIdElements(forwarding).isEmpty());
    }

    /**
     * Asserts that the identifiers that were generated by entities that are not local users (such as a chat room, or a
     * remote server) are part of a Message Carbons 'sent' copy.
     */
    @Test
    public void testAdjustRetainsNonLocalStanzaIdsInSentCarbon() {
        // Setup test fixture.
        final Message routed = newMessage(ROMEO, JULIET);
        addStanzaId(routed, "room-provided-id", ROOM.toBareJID());
        addStanzaId(routed, "remote-id", "remote.example");
        ArchiveStanzaIDUtil.addStanzaIDToRoutedStanza(routed, JULIET, IS_LOCAL_USER);
        final JID otherResource = new JID(ROMEO.toBareJID() + "/other");
        final Message carbon = newSentCarbon(routed, otherResource);

        // Execute system under test.
        ArchiveStanzaIDUtil.adjustForRecipient(carbon, otherResource, IS_LOCAL_USER);

        // Verify results.
        assertEquals(3, getForwardedStanzaIdElements(carbon).size());
        assertEquals("room-provided-id", StanzaIDUtil.findFirstUniqueAndStableStanzaID(getForwardedStanza(carbon), ROOM.toBareJID()));
        assertEquals("remote-id", StanzaIDUtil.findFirstUniqueAndStableStanzaID(getForwardedStanza(carbon), "remote.example"));
    }

    /**
     * Asserts that the identifier that is used in the archive of the recipient of a stanza is retained in a stanza that
     * is forwarded to that very recipient (as is the case for a Message Carbons 'received' copy).
     */
    @Test
    public void testAdjustRetainsOwnStanzaIdInForwardedStanza() {
        // Setup test fixture.
        final Message routed = newMessage(JULIET, ROMEO);
        final String id = ArchiveStanzaIDUtil.addStanzaIDToRoutedStanza(routed, ROMEO, IS_LOCAL_USER);
        final JID otherResource = new JID(ROMEO.toBareJID() + "/other");
        final Message carbon = newSentCarbon(routed, otherResource);

        // Execute system under test.
        final boolean result = ArchiveStanzaIDUtil.adjustForRecipient(carbon, otherResource, IS_LOCAL_USER);

        // Verify results.
        assertFalse(result);
        assertEquals(1, getForwardedStanzaIdElements(carbon).size());
        assertEquals(id, StanzaIDUtil.findFirstUniqueAndStableStanzaID(getForwardedStanza(carbon), ROMEO.toBareJID()));
    }

    /**
     * Asserts that the stanza that is delivered to a local recipient retains the identifier that is used in the archive
     * of that recipient.
     */
    @Test
    public void testAdjustRetainsStanzaIdOfRecipient() {
        // Setup test fixture.
        final Message routed = newMessage(ROMEO, JULIET);
        final String id = ArchiveStanzaIDUtil.addStanzaIDToRoutedStanza(routed, JULIET, IS_LOCAL_USER);

        // Execute system under test.
        final boolean result = ArchiveStanzaIDUtil.adjustForRecipient(routed, JULIET, IS_LOCAL_USER);

        // Verify results.
        assertFalse(result);
        assertEquals(1, getStanzaIdElements(routed).size());
        assertEquals(id, StanzaIDUtil.findFirstUniqueAndStableStanzaID(routed, JULIET.toBareJID()));
    }

    /**
     * Asserts that a stanza that is delivered to an entity that is not a local user is not modified (this
     * implementation does not add identifiers of local users to such stanzas in the first place).
     */
    @Test
    public void testAdjustDoesNotModifyStanzaDeliveredToNonLocalEntity() {
        // Setup test fixture.
        final Message routed = newMessage(ROMEO, BASTANIO);
        addStanzaId(routed, "juliets-id", JULIET.toBareJID());
        final String before = routed.toXML();

        // Execute system under test.
        final boolean result = ArchiveStanzaIDUtil.adjustForRecipient(routed, BASTANIO, IS_LOCAL_USER);

        // Verify results.
        assertFalse(result);
        assertEquals(before, routed.toXML());
    }

    /**
     * Asserts that no identifier is added to a message that was received from an entity that is not a local user (for
     * such a message, an identifier is added before it is routed, and its absence signals that the message was not
     * archived).
     */
    @Test
    public void testDoesNotAddStanzaIdToMessageReceivedFromRemoteEntity() {
        // Setup test fixture.
        final Message routed = newMessage(BASTANIO, ROMEO);

        // Execute system under test.
        final boolean result = ArchiveStanzaIDUtil.adjustForRecipient(routed, ROMEO, IS_LOCAL_USER);

        // Verify results.
        assertFalse(result);
        assertTrue(getStanzaIdElements(routed).isEmpty());
    }

    /**
     * Asserts that the Message Carbons 'sent' copy of a message that was addressed to an entity that is not a local
     * user does not contain an identifier: no identifier is added to such a message before it is routed, so none is
     * available to add to the copies of it that are delivered to its (local) sender.
     */
    @Test
    public void testAdjustDoesNotAddStanzaIdInSentCarbonOfMessageToRemoteEntity() {
        // Setup test fixture.
        final Message routed = newMessage(ROMEO, BASTANIO);
        final JID otherResource = new JID(ROMEO.toBareJID() + "/other");
        final Message carbon = newSentCarbon(routed, otherResource);

        // Execute system under test.
        final boolean result = ArchiveStanzaIDUtil.adjustForRecipient(carbon, otherResource, IS_LOCAL_USER);

        // Verify results.
        assertFalse(result);
        assertTrue(getForwardedStanzaIdElements(carbon).isEmpty());
    }

    /**
     * Asserts that two distinct messages that are addressed to an entity that is not a local user each obtain a
     * distinct identifier in the archive of their (local) sender.
     */
    @Test
    public void testUsesDistinctIdsForDistinctMessagesToRemoteEntity() throws Exception {
        // Setup test fixture.
        final Message first = newMessage(ROMEO, BASTANIO);
        final Message second = newMessage(ROMEO, BASTANIO);

        // Execute system under test.
        final String firstId = StanzaIDUtil.findFirstUniqueAndStableStanzaID(
            parse(ArchiveStanzaIDUtil.getArchivableStanzaXml(first, IS_LOCAL_USER, ROMEO, BASTANIO)), ROMEO.toBareJID());
        final String secondId = StanzaIDUtil.findFirstUniqueAndStableStanzaID(
            parse(ArchiveStanzaIDUtil.getArchivableStanzaXml(second, IS_LOCAL_USER, ROMEO, BASTANIO)), ROMEO.toBareJID());

        // Verify results.
        assertNotNull(firstId);
        assertNotNull(secondId);
        assertNotEquals(firstId, secondId);
    }

    /**
     * Asserts that a (spoofed) stanza-id that claims to be generated by a local user is removed from a stanza that is
     * routed to a remote entity, even though no new identifier is generated for that (non-local) archive owner.
     */
    @Test
    public void testRemovesSpoofedStanzaIdsOfLocalUsersFromRoutedStanzaToRemoteRecipient() {
        // Setup test fixture.
        final Message input = newMessage(ROMEO, BASTANIO);
        addStanzaId(input, "spoofed-sender-id", ROMEO.toBareJID());
        addStanzaId(input, "remote-id", "remote.example");

        // Execute system under test.
        final String id = ArchiveStanzaIDUtil.addStanzaIDToRoutedStanza(input, BASTANIO, IS_LOCAL_USER);

        // Verify results.
        assertNull(id);
        assertNull(StanzaIDUtil.findFirstUniqueAndStableStanzaID(input, ROMEO.toBareJID()));
        assertEquals("remote-id", StanzaIDUtil.findFirstUniqueAndStableStanzaID(input, "remote.example"));
    }

    /**
     * Asserts that a spoofed stanza-id that survives routing to a remote entity is not later reused as the identifier
     * in the archive of the local sender: a fresh, random identifier is generated instead.
     */
    @Test
    public void testArchiveDoesNotReuseSpoofedStanzaIdAfterRoutingToRemoteEntity() throws Exception {
        // Setup test fixture.
        final Message input = newMessage(ROMEO, BASTANIO);
        addStanzaId(input, "spoofed-sender-id", ROMEO.toBareJID());

        // Execute system under test.
        ArchiveStanzaIDUtil.addStanzaIDToRoutedStanza(input, BASTANIO, IS_LOCAL_USER);
        final Message archived = parse(ArchiveStanzaIDUtil.getArchivableStanzaXml(input, IS_LOCAL_USER, ROMEO, BASTANIO));

        // Verify results.
        final String archivedId = StanzaIDUtil.findFirstUniqueAndStableStanzaID(archived, ROMEO.toBareJID());
        assertNotNull(archivedId);
        assertNotEquals("spoofed-sender-id", archivedId);
    }

    /**
     * Asserts that an identifier that claims to be generated by a local user is removed from a message that is
     * addressed to a chat room (a message that this plugin does not archive), while the identifier of the room itself
     * is retained.
     */
    @Test
    public void testRemovesSpoofedStanzaIdFromMessageToChatRoom() {
        // Setup test fixture.
        final Message input = newMessage(ROMEO, ROOM);
        input.setType(Message.Type.groupchat);
        addStanzaId(input, "spoofed-id", JULIET.toBareJID());
        addStanzaId(input, "room-provided-id", ROOM.toBareJID());

        // Execute system under test.
        final boolean result = ArchiveStanzaIDUtil.removeSpoofedStanzaIDs(input, IS_LOCAL_USER);

        // Verify results.
        assertTrue(result);
        assertEquals(1, getStanzaIdElements(input).size());
        assertNull(StanzaIDUtil.findFirstUniqueAndStableStanzaID(input, JULIET.toBareJID()));
        assertEquals("room-provided-id", StanzaIDUtil.findFirstUniqueAndStableStanzaID(input, ROOM.toBareJID()));
    }

    /**
     * Asserts that an identifier that claims to be generated by a local user is removed from a message that has no
     * body (such as a chat state notification), which this plugin does not archive.
     */
    @Test
    public void testRemovesSpoofedStanzaIdFromMessageWithoutBody() {
        // Setup test fixture.
        final Message input = new Message();
        input.setFrom(ROMEO);
        input.setTo(JULIET);
        input.setType(Message.Type.chat);
        input.getElement().addElement("composing", "http://jabber.org/protocol/chatstates");
        addStanzaId(input, "spoofed-id", JULIET.toBareJID());

        // Execute system under test.
        final boolean result = ArchiveStanzaIDUtil.removeSpoofedStanzaIDs(input, IS_LOCAL_USER);

        // Verify results.
        assertTrue(result);
        assertTrue(getStanzaIdElements(input).isEmpty());
    }

    /**
     * Asserts that an identifier that claims to be generated by a local user is removed from a message that was
     * received from a remote entity.
     */
    @Test
    public void testRemovesSpoofedStanzaIdFromMessageOfRemoteSender() {
        // Setup test fixture.
        final Message input = newMessage(BASTANIO, ROMEO);
        addStanzaId(input, "spoofed-id", ROMEO.toBareJID());

        // Execute system under test.
        final boolean result = ArchiveStanzaIDUtil.removeSpoofedStanzaIDs(input, IS_LOCAL_USER);

        // Verify results.
        assertTrue(result);
        assertTrue(getStanzaIdElements(input).isEmpty());
    }

    /**
     * Asserts that identifiers that were generated by entities that are not local user accounts are retained.
     */
    @Test
    public void testRetainsStanzaIdsOfNonLocalUsers() {
        // Setup test fixture.
        final Message input = newMessage(BASTANIO, ROMEO);
        addStanzaId(input, "remote-id", "remote.example");
        addStanzaId(input, "room-provided-id", ROOM.toBareJID());
        addStanzaId(input, "domain-id", LOCAL_DOMAIN);

        // Execute system under test.
        final boolean result = ArchiveStanzaIDUtil.removeSpoofedStanzaIDs(input, IS_LOCAL_USER);

        // Verify results.
        assertFalse(result);
        assertEquals(3, getStanzaIdElements(input).size());
    }

    /**
     * Asserts that identifiers in a stanza that is forwarded by the message being processed are left as-is: those can
     * legitimately refer to a local user (as is the case for Message Carbons and MAM results).
     */
    @Test
    public void testRetainsStanzaIdsOfForwardedStanza() {
        // Setup test fixture.
        final Message routed = newMessage(ROMEO, JULIET);
        addStanzaId(routed, "juliets-id", JULIET.toBareJID());
        final JID otherResource = new JID(ROMEO.toBareJID() + "/other");
        final Message carbon = newSentCarbon(routed, otherResource);

        // Execute system under test.
        final boolean result = ArchiveStanzaIDUtil.removeSpoofedStanzaIDs(carbon, IS_LOCAL_USER);

        // Verify results.
        assertFalse(result);
        assertEquals(1, getForwardedStanzaIdElements(carbon).size());
        assertEquals("juliets-id", StanzaIDUtil.findFirstUniqueAndStableStanzaID(getForwardedStanza(carbon), JULIET.toBareJID()));
    }

    /**
     * Asserts that an element that has no 'by' attribute is left as-is, while an element of which the 'by' attribute
     * cannot be parsed as a JID is removed, as are the elements that refer to a local user.
     */
    @Test
    public void testToleratesMalformedElements() {
        // Setup test fixture.
        final Message input = newMessage(ROMEO, JULIET);
        input.getElement().addElement(QName.get("stanza-id", "urn:xmpp:sid:0")).addAttribute("id", "no-by-attribute");
        addStanzaId(input, "unparsable-by", "not a jid@@@");
        addStanzaId(input, "spoofed-id", JULIET.toBareJID());

        // Execute system under test.
        final boolean result = ArchiveStanzaIDUtil.removeSpoofedStanzaIDs(input, IS_LOCAL_USER);

        // Verify results.
        assertTrue(result);
        assertEquals(1, getStanzaIdElements(input).size());
        assertEquals("no-by-attribute", getStanzaIdElements(input).get(0).attributeValue("id"));
        assertNull(StanzaIDUtil.findFirstUniqueAndStableStanzaID(input, JULIET.toBareJID()));
    }

    /**
     * Asserts that a message that holds no identifiers at all is left untouched.
     */
    @Test
    public void testWithoutStanzaIds() {
        // Setup test fixture.
        final Message input = newMessage(ROMEO, JULIET);
        final String before = input.toXML();

        // Execute system under test.
        final boolean result = ArchiveStanzaIDUtil.removeSpoofedStanzaIDs(input, IS_LOCAL_USER);

        // Verify results.
        assertFalse(result);
        assertEquals(before, input.toXML());
    }

    /**
     * Asserts that an identifier in a stanza that is forwarded by a stanza that was provided by another client is not
     * attributed to the entity that the stanza is delivered to: such an identifier was not generated by this server.
     */
    @Test
    public void testAdjustRemovesForgedStanzaIdFromClientSuppliedForward() {
        // Setup test fixture.
        final Message forged = newMessage(ROMEO, JULIET);
        addStanzaId(forged, "forged-id", JULIET.toBareJID());
        final JID attacker = new JID("mercutio@" + LOCAL_DOMAIN + "/street");
        final Message input = newCarbonEnvelope(forged, attacker, ROMEO);

        // Execute system under test.
        final boolean result = ArchiveStanzaIDUtil.adjustForRecipient(input, ROMEO, IS_LOCAL_USER);

        // Verify results.
        assertTrue(result);
        assertTrue(getForwardedStanzaIdElements(input).isEmpty());
        assertNull(StanzaIDUtil.findFirstUniqueAndStableStanzaID(getForwardedStanza(input), ROMEO.toBareJID()));
    }

    /**
     * Asserts that an identifier that is already attributed to the entity that a stanza is delivered to is removed
     * when it is part of a stanza that is forwarded by a stanza that was provided by another client.
     */
    @Test
    public void testAdjustRemovesForgedStanzaIdAttributedToRecipient() {
        // Setup test fixture.
        final Message forged = newMessage(ROMEO, JULIET);
        addStanzaId(forged, "forged-id", ROMEO.toBareJID());
        final JID attacker = new JID("mercutio@" + LOCAL_DOMAIN + "/street");
        final Message input = newCarbonEnvelope(forged, attacker, ROMEO);

        // Execute system under test.
        final boolean result = ArchiveStanzaIDUtil.adjustForRecipient(input, ROMEO, IS_LOCAL_USER);

        // Verify results.
        assertTrue(result);
        assertTrue(getForwardedStanzaIdElements(input).isEmpty());
    }

    /**
     * Asserts that an identifier that was provided by a remote entity for a local user is removed from a stanza that
     * it forwards.
     */
    @Test
    public void testAdjustRemovesForgedStanzaIdFromRemotelyProvidedForward() {
        // Setup test fixture.
        final Message forged = newMessage(ROMEO, JULIET);
        addStanzaId(forged, "forged-id", ROMEO.toBareJID());
        final Message input = newCarbonEnvelope(forged, BASTANIO, ROMEO);

        // Execute system under test.
        final boolean result = ArchiveStanzaIDUtil.adjustForRecipient(input, ROMEO, IS_LOCAL_USER);

        // Verify results.
        assertTrue(result);
        assertTrue(getForwardedStanzaIdElements(input).isEmpty());
    }

    /**
     * Asserts that a forged identifier is removed from a stanza that is forwarded by a stanza that is itself forwarded
     * by a stanza that was provided by a client.
     */
    @Test
    public void testAdjustRemovesForgedStanzaIdFromNestedForward() {
        // Setup test fixture.
        final Message forged = newMessage(ROMEO, JULIET);
        addStanzaId(forged, "forged-id", ROMEO.toBareJID());
        final JID attacker = new JID("mercutio@" + LOCAL_DOMAIN + "/street");
        final Message inner = newCarbonEnvelope(forged, ROMEO.asBareJID(), ROMEO);
        final Message input = newCarbonEnvelope(inner, attacker, ROMEO);

        // Execute system under test.
        final boolean result = ArchiveStanzaIDUtil.adjustForRecipient(input, ROMEO, IS_LOCAL_USER);

        // Verify results.
        assertTrue(result);
        assertTrue(input.getElement().selectNodes("//*[local-name()='stanza-id']").isEmpty());
    }

    /**
     * Asserts that the identifier of the archive owner is retained in the result of a query of that archive, which is
     * generated by this server rather than provided by a client.
     */
    @Test
    public void testAdjustRetainsStanzaIdInArchiveQueryResult() {
        // Setup test fixture.
        final Message archived = newMessage(JULIET, ROMEO);
        addStanzaId(archived, "romeos-id", ROMEO.toBareJID());
        final Message input = new Message();
        input.setFrom(ROMEO.asBareJID());
        input.setTo(ROMEO);
        final Element mamResult = input.getElement().addElement(QName.get("result", "urn:xmpp:mam:2"));
        mamResult.addAttribute("id", "romeos-id");
        final Element forwarded = mamResult.addElement(QName.get("forwarded", "urn:xmpp:forward:0"));
        forwarded.add(archived.getElement().createCopy());

        // Execute system under test.
        final boolean result = ArchiveStanzaIDUtil.adjustForRecipient(input, ROMEO, IS_LOCAL_USER);

        // Verify results.
        assertFalse(result);
        final Message forwardedStanza = new Message(mamResult
            .element(QName.get("forwarded", "urn:xmpp:forward:0"))
            .element("message"));
        assertEquals("romeos-id", StanzaIDUtil.findFirstUniqueAndStableStanzaID(forwardedStanza, ROMEO.toBareJID()));
    }

    /**
     * Asserts that a stanza that holds no identifier at all is not modified when it is delivered.
     */
    @Test
    public void testAdjustWithoutStanzaIds() {
        // Setup test fixture.
        final Message routed = newMessage(JULIET, ROMEO);
        final String before = routed.toXML();

        // Execute system under test.
        final boolean result = ArchiveStanzaIDUtil.adjustForRecipient(routed, ROMEO, IS_LOCAL_USER);

        // Verify results.
        assertFalse(result);
        assertEquals(before, routed.toXML());
    }

    /**
     * Asserts that a stanza of which the forwarded stanzas are nested deeper than the maximum that is processed does
     * not cause an error.
     */
    @Test
    public void testAdjustToleratesDeeplyNestedStanzas() {
        // Setup test fixture.
        final Message innermost = newMessage(ROMEO, JULIET);
        addStanzaId(innermost, "some-id", JULIET.toBareJID());
        Message input = innermost;
        for (int i = 0; i < 50; i++) {
            input = newCarbonEnvelope(input, ROMEO.asBareJID(), ROMEO);
        }

        // Execute system under test.
        final boolean result = ArchiveStanzaIDUtil.adjustForRecipient(input, ROMEO, IS_LOCAL_USER);

        // Verify results.
        assertFalse(result);
    }

    /**
     * Tests the functionality of adjusting and ensuring that the stanza ID  in deeply nested carbon-copy message
     * envelopes is applied correctly and reaches its intended recipient.
     */
    @Test
    public void testAdjustReachesStanzaIdInNestedEnvelopes() {
        // Setup test fixture.
        final Message forged = newMessage(ROMEO, JULIET);
        addStanzaId(forged, "forged-id", JULIET.toBareJID());
        Message input = forged;
        for (int i = 0; i < 4; i++) {
            input = newCarbonEnvelope(input, new JID("mercutio@" + LOCAL_DOMAIN + "/street"), ROMEO);
        }

        // Execute system under test.
        final boolean result = ArchiveStanzaIDUtil.adjustForRecipient(input, ROMEO, IS_LOCAL_USER);

        // Verify results.
        assertTrue(result);
        assertTrue(input.getElement().selectNodes("//*[local-name()='stanza-id']").isEmpty());
    }

    /**
     * Asserts that an element of which the 'by' attribute cannot be parsed as a JID does not prevent the adjustment of
     * the elements that follow it.
     */
    @Test
    public void testAdjustToleratesMalformedByBeforeValidId() {
        // Setup test fixture.
        final Message routed = newMessage(ROMEO, JULIET);
        addStanzaId(routed, "unparsable-by", "not a jid@@@");
        addStanzaId(routed, "juliets-id", JULIET.toBareJID());
        final JID otherResource = new JID(ROMEO.toBareJID() + "/other");
        final Message carbon = newSentCarbon(routed, otherResource);

        // Execute system under test.
        final boolean result = ArchiveStanzaIDUtil.adjustForRecipient(carbon, otherResource, IS_LOCAL_USER);

        // Verify results.
        assertTrue(result);
        assertNull(StanzaIDUtil.findFirstUniqueAndStableStanzaID(getForwardedStanza(carbon), JULIET.toBareJID()));
        assertEquals("juliets-id", StanzaIDUtil.findFirstUniqueAndStableStanzaID(getForwardedStanza(carbon), ROMEO.toBareJID()));
    }


    private static Message newSentCarbon(final Message original, final JID to) {
        // XEP-0280: a carbon copy is addressed from the bare JID of the account to each of its full JIDs.
        return newCarbonEnvelope(original, to.asBareJID(), to);
    }

    /**
     * Creates a Message Carbons-like envelope that forwards the provided stanza. Unlike {@link #newSentCarbon(Message,
     * JID)}, the 'from' address can be chosen freely, which allows an envelope that was provided by a client (rather
     * than generated by the server) to be simulated.
     */
    private static Message newCarbonEnvelope(final Message original, final JID from, final JID to)
    {
        final Message carbon = new Message();
        carbon.setType(original.getType());
        carbon.setFrom(from);
        carbon.setTo(to);
        final Element sent = carbon.getElement().addElement(QName.get("sent", "urn:xmpp:carbons:2"));
        final Element forwarded = sent.addElement(QName.get("forwarded", "urn:xmpp:forward:0"));
        forwarded.add(original.getElement().createCopy());
        return carbon;
    }

    private static Message getForwardedStanza(final Message carbon) {
        return new Message(carbon.getElement()
            .element(QName.get("sent", "urn:xmpp:carbons:2"))
            .element(QName.get("forwarded", "urn:xmpp:forward:0"))
            .element("message"));
    }

    private static List<Element> getForwardedStanzaIdElements(final Message carbon) {
        return getForwardedStanza(carbon).getElement().elements(QName.get("stanza-id", "urn:xmpp:sid:0"));
    }
}
