package com.hfcaller

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.net.ServerSocket
import java.security.KeyStore
import java.util.UUID

@RunWith(AndroidJUnit4::class)
class GroupDirectConnectionTest {
    @Test fun pairedGroupTextTravelsOverPinnedTlsAndRequiresAcceptedCurrentRoster() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val a = "group-a-${UUID.randomUUID()}"
        val b = "group-b-${UUID.randomUUID()}"
        val ga = "$a-groups"
        val gb = "$b-groups"
        val port = ServerSocket(0).use { it.localPort }
        try {
            val ia = PeerIdentity(a)
            val ib = PeerIdentity(b)
            ChatStore(context,a).use { ca ->
                ChatStore(context,b).use { cb ->
                    ca.pair(Peer("B","+12025550114","127.0.0.1",ib.pin))
                    cb.pair(Peer("A","+12025550115","127.0.0.1",ia.pin))
                    GroupStore(context,ia.pin,{ p -> ca.peers().any { it.pin == p } },ga).use { sa ->
                        GroupStore(context,ib.pin,{ p -> cb.peers().any { it.pin == p } },gb).use { sb ->
                            val roster=GroupRoster(UUID.randomUUID().toString(),1,"Group",ia.pin,
                                ia.registrationPublicKey(),listOf(ia.pin,ib.pin).sorted())
                            val envelope=ia.signGroupRoster(roster)
                            sa.createOwned(envelope)
                            sb.offer(envelope,ia.pin)
                            val first=sa.queueText(roster.groupId,"مرحبا")
                            DirectConnection(ib,cb,port,groups=sb).use { receiver ->
                                receiver.start()
                                eventually { receiver.available.value == true }
                                DirectConnection(ia,ca,port,groups=sa).use { sender ->
                                    sender.sendGroup(roster.groupId)
                                    eventually { sender.status.value.isNotBlank() }
                                    assertTrue(sb.history(roster.groupId).isEmpty())
                                    assertEquals(0 to 1,sa.deliveryCounts(roster.groupId,first))
                                    sb.accept(sb.get(roster.groupId)!!.verified)
                                    // The failed batch may still be releasing its single-flight slot.
                                    eventually {
                                        sender.sendGroup(roster.groupId)
                                        sa.deliveryCounts(roster.groupId,first)==(1 to 1)
                                    }
                                    assertEquals(listOf("مرحبا"),sb.history(roster.groupId).map { it.body })
                                    val removed=roster.copy(revision=2,memberPins=listOf(ia.pin))
                                    val removal=ia.signGroupRoster(removed)
                                    sa.changeOwned(sa.get(roster.groupId)!!.verified,removal)
                                    sb.offer(removal,ia.pin)
                                    assertEquals(GroupLocalState.REMOVED,sb.get(roster.groupId)!!.state)
                                    assertTrue(runCatching { sa.queueText(roster.groupId,"blocked") }.isFailure)
                                    assertFalse(sb.permitsTraffic(roster.groupId,ia.pin,1))
                                }
                            }
                        }
                    }
                }
            }
        } finally {
            listOf(a,b,ga,gb).forEach { context.deleteDatabase(it) }
            KeyStore.getInstance("AndroidKeyStore").apply {
                load(null); deleteEntry(a); deleteEntry(b)
            }
        }
    }

    private fun eventually(condition: ()->Boolean) {
        repeat(200) { if(condition()) return; Thread.sleep(100) }
        throw AssertionError("Expected group connection state did not arrive")
    }
}
