package com.genzo.vpn.core

import io.nekohasekai.libbox.NetworkInterface
import io.nekohasekai.libbox.NetworkInterfaceIterator
import io.nekohasekai.libbox.RoutePrefix
import io.nekohasekai.libbox.RoutePrefixIterator
import io.nekohasekai.libbox.StringIterator

internal class ListStringIterator(private val values: List<String>) : StringIterator {
    private var index = 0
    override fun hasNext(): Boolean = index < values.size
    override fun len(): Int = values.size
    override fun next(): String = values[index++]
}

internal class ListNetworkInterfaceIterator(private val values: List<NetworkInterface>) : NetworkInterfaceIterator {
    private var index = 0
    override fun hasNext(): Boolean = index < values.size
    override fun next(): NetworkInterface = values[index++]
}

internal fun strings(iterator: StringIterator?): List<String> = buildList {
    if (iterator != null) while (iterator.hasNext()) add(iterator.next())
}

internal fun routePrefixes(iterator: RoutePrefixIterator?): List<RoutePrefix> = buildList {
    if (iterator != null) while (iterator.hasNext()) add(iterator.next())
}
