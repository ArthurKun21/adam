/*
 * Copyright (C) 2021 Anton Malinskiy
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *      http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */

package com.malinskiy.adam.server.junit5

import com.malinskiy.adam.AndroidDebugBridgeClient
import com.malinskiy.adam.server.stub.AndroidDebugBridgeServer
import com.malinskiy.adam.server.stub.dsl.Session
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import org.junit.jupiter.api.extension.AfterEachCallback
import org.junit.jupiter.api.extension.BeforeEachCallback
import org.junit.jupiter.api.extension.ExtensionContext
import kotlin.reflect.KMutableProperty
import kotlin.reflect.full.createType
import kotlin.reflect.full.hasAnnotation
import kotlin.reflect.full.isSubtypeOf
import kotlin.reflect.full.memberProperties

public class AdbServerExtension : BeforeEachCallback, AfterEachCallback {
    public lateinit var server: AndroidDebugBridgeServer
    public val client: AndroidDebugBridgeClient
        get() = server.client

    public fun session(block: suspend Session.() -> Unit) {
        server.session(block)
    }

    override fun beforeEach(context: ExtensionContext) {
        server = AndroidDebugBridgeServer()
        server.start()

        val instance = context.requiredTestInstance
        for (property in instance::class.memberProperties.filterIsInstance<KMutableProperty<*>>()) {
            val type = property.returnType
            when {
                property.hasAnnotation<AdbServer>() && type.isSubtypeOf(AndroidDebugBridgeServer::class.createType()) ->
                    property.setter.call(instance, server)

                property.hasAnnotation<AdbClient>() && type.isSubtypeOf(AndroidDebugBridgeClient::class.createType()) ->
                    property.setter.call(instance, client)
            }
        }
    }

    override fun afterEach(context: ExtensionContext) {
        runBlocking {
            withContext(NonCancellable) {
                server.dispose()
            }
        }
    }
}
