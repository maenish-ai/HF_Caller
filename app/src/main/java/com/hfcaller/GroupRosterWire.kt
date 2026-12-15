package com.hfcaller

import java.io.DataInputStream
import java.io.DataOutputStream
import java.security.MessageDigest

/** Owner-signed roster, direct mutually pinned TLS only. No automatic invitation acceptance. */
internal object GroupRosterWire {
    const val OPERATION=12
    private const val READY=0x52
    private const val VERSION=1
    private const val ACK=0x41
    private fun digest(frame:ByteArray)=MessageDigest.getInstance("SHA-256").digest(frame)

    fun send(input:DataInputStream,output:DataOutputStream,load:()->PendingRoster?,
             acknowledge:(PendingRoster,ByteArray)->Unit):Boolean {
        require(input.readUnsignedByte()==READY && input.readUnsignedByte()==VERSION)
        val pending=load()?:return false
        val frame=pending.frame.copyOf()
        require(frame.size in 1..GroupRosterCodec.MAX_ENVELOPE)
        output.writeInt(frame.size);output.write(frame);output.flush()
        require(input.readUnsignedByte()==ACK)
        val received=ByteArray(32).apply(input::readFully)
        require(MessageDigest.isEqual(digest(frame),received))
        acknowledge(pending,received)
        return true
    }

    fun receive(input:DataInputStream,output:DataOutputStream,commit:(ByteArray)->Unit) {
        output.writeByte(READY);output.writeByte(VERSION);output.flush()
        val size=input.readInt()
        require(size in 1..GroupRosterCodec.MAX_ENVELOPE)
        val frame=ByteArray(size).apply(input::readFully)
        val hash=digest(frame)
        commit(frame)
        output.writeByte(ACK);output.write(hash);output.flush()
    }
}
