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

package com.malinskiy.adam.server.junit4

import com.malinskiy.adam.AndroidDebugBridgeClient
import com.malinskiy.adam.request.misc.GetAdbServerVersionRequest
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Rule
import org.junit.Test

public class AdbServerRuleTest {
    @get:Rule
    public val server: AdbServerRule = AdbServerRule()
    public val client: AndroidDebugBridgeClient
        get() = server.client

    @Test
    public fun test() {
        server.session {
            expectAdbServerVersion()
                .accept()
                .respondAdbServerVersion(41)
        }

        runBlocking {
            val version = client.execute(GetAdbServerVersionRequest())
            assertEquals(41, version)
        }
    }

    @Test
    public fun testHandlerFailureReachesTestThread() {
        server.session {
            expectAdbServerVersion().accept().respondAdbServerVersion(41)
            throw AssertionError("expected handler failure")
        }
        val error = assertThrows(AssertionError::class.java) {
            runBlocking {
                client.execute(GetAdbServerVersionRequest())
                server.server.dispose()
            }
        }
        assertEquals("expected handler failure", error.message)
    }
}
