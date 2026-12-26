package com.genzo.vpn.latency

import com.genzo.vpn.core.GenzoVpnService
import java.io.IOException
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Socket
import javax.net.SocketFactory

class ProtectedSocketFactory(
    private val delegate: SocketFactory = SocketFactory.getDefault(),
    private val protector: (Socket) -> Unit = { socket ->
        val service = GenzoVpnService.activeService
            ?: throw IOException("Genzo VPN service is not active")
        service.protectSocket(socket)
    },
) : SocketFactory() {
    override fun createSocket(): Socket = delegate.createSocket().also(protector)

    override fun createSocket(host: String, port: Int): Socket =
        connected(delegate.createSocket(), InetSocketAddress(host, port))

    override fun createSocket(host: String, port: Int, localHost: InetAddress, localPort: Int): Socket {
        val socket = delegate.createSocket()
        socket.bind(InetSocketAddress(localHost, localPort))
        return connected(socket, InetSocketAddress(host, port))
    }

    override fun createSocket(address: InetAddress, port: Int): Socket =
        connected(delegate.createSocket(), InetSocketAddress(address, port))

    override fun createSocket(
        address: InetAddress,
        port: Int,
        localAddress: InetAddress,
        localPort: Int,
    ): Socket {
        val socket = delegate.createSocket()
        socket.bind(InetSocketAddress(localAddress, localPort))
        return connected(socket, InetSocketAddress(address, port))
    }

    private fun connected(socket: Socket, endpoint: InetSocketAddress): Socket {
        protector(socket)
        socket.connect(endpoint, 10_000)
        return socket
    }
}
