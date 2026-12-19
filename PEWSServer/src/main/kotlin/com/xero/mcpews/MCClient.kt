package com.xero.mcpews

import com.google.gson.Gson
import com.google.gson.GsonBuilder
import com.xero.mcpews.command.Command
import com.xero.mcpews.command.CommandResponse
import com.xero.mcpews.command.Origin
import com.xero.mcpews.event.Event
import com.xero.mcpews.event.EventType
import com.xero.mcpews.frame.CommandBody
import com.xero.mcpews.frame.ErrorBody
import com.xero.mcpews.frame.EventBody
import com.xero.mcpews.frame.Frame
import com.xero.mcpews.frame.Purpose
import com.xero.mcpews.frame.ResponseBody
import com.xero.mcpews.frame.SubscribeBody
import com.xero.mcpews.frame.UnknownFrame
import com.xero.mcpews.frame.UnsubscribeBody
import org.java_websocket.WebSocket
import java.util.concurrent.ConcurrentHashMap

/**
 * This class represents a Minecraft client, providing method to interact with remote client.
 * @author ProjectXero
 */
open class MCClient internal constructor(
    server: WSServer,
    conn: WebSocket,
    factory: MCListenerFactory
) {
    private var mServer: WSServer? = server
    private var mConnection: WebSocket? = conn
    private var mListener: MCListener? = null
    private var mIsDestroyed: Boolean = false
    private var mReceivers: MutableMap<String, MCEventReceiver<*>>? = null
    private var mCommandSessions: MutableMap<String, Command>? = null

    init {
        mIsDestroyed = false
        mReceivers = ConcurrentHashMap()
        mCommandSessions = ConcurrentHashMap()
        try {
            mListener = factory.create(conn)
        } catch (e: Exception) {
            factory.onException(e)
        }
        if (mListener == null) throw NullPointerException()
        try {
            mListener!!.onCreate(this)
        } catch (e: Exception) {
            mListener!!.onException(this, e)
        }
    }

    /**
     * Whether this connection negotiated the wsencrypt subprotocol.
     */
    fun requiresEncryption(): Boolean = mConnection?.draft is WSEncrypt

    @JvmName("onDestroy")
    internal fun onDestroy() {
        if (mIsDestroyed) return
        mListener?.onDestroy(this)
        mIsDestroyed = true
        mServer = null
        mConnection = null
        mListener = null
        mReceivers = null
    }

    @JvmName("onMessage")
    internal fun onMessage(message: String) {
        val frame = Frame.fromJson(message)
        when (frame.purpose) {
            Purpose.EVENT -> onReceiveEvent(frame.body as EventBody)
            Purpose.ERROR -> onMCError(frame.body as ErrorBody)
            Purpose.COMMAND_RESPONSE -> onCommandResponse(frame.header!!.requestId!!, frame.body as ResponseBody)
            null -> {
                val unf = frame as UnknownFrame
                System.err.println("Unknown Frame: $message")
                onError(unf.exception)
            }
            else -> {}
        }
    }

    @JvmName("onError")
    internal fun onError(ex: Exception) {
        mListener?.onException(this, ex)
    }

    private fun ensureAvailable() {
        if (mIsDestroyed) throw IllegalStateException("Client has been destroyed.")
    }

    @Suppress("UNCHECKED_CAST")
    private fun onReceiveEvent(body: EventBody) {
        val name = body.eventName!!
        val receiver = mReceivers!![name] as MCEventReceiver<Event>?
        if (receiver != null) {
            try {
                receiver.onReceiveEvent(this, body.properties!!)
            } catch (e: Exception) {
                mListener?.onException(this, e)
            }
        }
    }

    private fun onMCError(error: MCError) {
        mListener?.onError(this, error)
    }

    @Suppress("UNCHECKED_CAST")
    private fun onCommandResponse(requestId: String, body: ResponseBody) {
        val request = mCommandSessions!!.remove(requestId)!!
        val response = request.deserializeResponse(body.originJson, gson) as CommandResponse<Command>?
        val receiver = request.responseReceiver as MCResponseReceiver<CommandResponse<Command>>?
        if (receiver == null) return
        try {
            response!!.source = request
            receiver.onReceiveResponse(this, response)
        } catch (e: Exception) {
            mListener?.onException(this, e)
        }
    }

    /**
     * Return whether the client is connected to .
     * @return true if the client is connected.
     */
    fun isAvailable(): Boolean = !mIsDestroyed

    /**
     * Close this connection.
     */
    fun destroy() {
        ensureAvailable()
        val connection = mConnection!!
        if (!connection.isClosing || !connection.isClosed) {
            connection.close()
        }
    }

    /**
     * Register a `EventReceiver` in the client and subscribe a specified event.
     * If this event is subscribed, it will let the new receiver replace the old one.
     * @param type the specified type of event to subscribe
     * @param receiver the receiver to receive events of the specified type
     * @return This MCClient object to allow for chaining of calls to methods
     */
    fun registerReceiver(type: EventType, receiver: MCEventReceiver<*>?): MCClient {
        ensureAvailable()
        subscribe(type.id, receiver)
        return this
    }

    /**
     * Unregister a `EventReceiver` in the client and unsubscribe a specified event.
     * If this event is not subscribed, it will do nothing.
     */
    fun unregisterReceiver(type: EventType): MCClient {
        ensureAvailable()
        unsubscribe(type.id)
        return this
    }

    /**
     * Register a `EventReceiver` in the client and subscribe a specified event.
     * @deprecated Using string to specify a type of event is inconvenient and not recommended.
     */
    @Deprecated("Using string to specify a type of event is inconvenient and not recommended.")
    fun registerReceiver(type: String, receiver: MCEventReceiver<Event.Raw>?): MCClient {
        ensureAvailable()
        if (EventType.fromId(type) != null) throw IllegalArgumentException("Event Type $type has already exists")
        subscribe(type, receiver)
        return this
    }

    /**
     * Unregister a `EventReceiver` in the client and unsubscribe a specified event.
     * @deprecated Using string to specify a type of event is inconvenient and not recommended.
     */
    @Deprecated("Using string to specify a type of event is inconvenient and not recommended.")
    fun unregisterReceiver(type: String): MCClient {
        ensureAvailable()
        if (EventType.fromId(type) != null) throw IllegalArgumentException("Event Type $type has already exists")
        unsubscribe(type)
        return this
    }

    /**
     * Test events of a specified type can be received by any registered `EventReceiver`.
     */
    fun canReceiveEvent(type: EventType): Boolean {
        return !mIsDestroyed || mReceivers!!.containsKey(type.id)
    }

    /**
     * Return whether a receiver exists which receives events of a specified type.
     */
    fun getReceiver(type: EventType): MCEventReceiver<*>? {
        ensureAvailable()
        return mReceivers!![type.id]
    }

    /**
     * Request current Minecraft client to execute a command.
     */
    fun sendCommand(command: Command): MCClient {
        ensureAvailable()
        sendCommand(Origin.PLAYER, command)
        return this
    }

    /**
     * Request current Minecraft client to execute a command.
     */
    fun sendCommand(origin: Origin, command: Command): MCClient {
        ensureAvailable()
        sendFrame(Frame.fromBody(CommandBody.create(origin, command)), command)
        return this
    }

    /**
     * Request current Minecraft client to execute a command.
     */
    fun sendCommand(origin: Origin, command: String): MCClient {
        ensureAvailable()
        sendFrame(Frame.fromBody(CommandBody.create(origin, command)))
        return this
    }

    /**
     * Request current Minecraft client to execute a command.
     * @deprecated Using string command is not recommend. Please use `sendCommand(Origin, Command)` instead.
     */
    @Deprecated("Using string command is not recommend. Please use sendCommand(Origin, Command) instead.")
    fun sendCommand(
        origin: Origin,
        command: String,
        receiver: MCResponseReceiver<Command.StringResponse>?
    ): MCClient {
        ensureAvailable()
        val cmd = Command.StringCommand.create(command).responseTo(receiver)
        sendFrame(Frame.fromBody(CommandBody.create(origin, command)), cmd)
        return this
    }


    private fun subscribe(name: String, receiver: MCEventReceiver<*>?) {
        if (receiver == null) throw IllegalArgumentException("Receiver cannot be null")
        if (mReceivers!!.put(name, receiver) == null)
            mConnection!!.send(Frame.fromBody(SubscribeBody.create(name)).toJson())
    }

    private fun unsubscribe(name: String) {
        if (mReceivers!!.remove(name) != null)
            mConnection!!.send(Frame.fromBody(UnsubscribeBody.create(name)).toJson())
    }

    private fun sendFrame(frame: Frame, command: Command? = null) {
        if (command != null) {
            mCommandSessions!![frame.header!!.requestId!!] = command
        }
        mConnection!!.send(frame.toJson())
    }

    companion object {
        @JvmField
        var gson: Gson = GsonBuilder().create()
    }
}
