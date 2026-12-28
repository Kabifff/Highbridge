package org.highbridge.app

import java.io.File
import org.junit.Test
import org.junit.Rule
import org.junit.rules.TemporaryFolder

class PendingWipeTest {
    @get:Rule val tmp = TemporaryFolder()
    @Test fun retryUntilVerified() {
        val marker = File(tmp.root, "pending")
        val wipe = PendingWipe(marker)
        check(wipe.resume { error("unexpected erase") })
        check(wipe.request())
        check(!wipe.resume { false })
        check(!wipe.resume { error("interrupted") })
        check(marker.exists())
        check(PendingWipe(marker).resume { true })
        check(!marker.exists())
    }

    @Test fun preserveRuntimeAndReportUnreadableDirectory() {
        val files = tmp.newFolder("files")
        val runtime = File(files, "chaquopy").apply { mkdir() }
        val data = File(files, "history").apply { writeText("test") }
        val wipe = PendingWipe(File(tmp.root, "marker"))
        check(!wipe.eraseFiles(files, tmp.newFile()))
        check(runtime.exists() && !data.exists())
        check(wipe.eraseFiles(files))
    }
}
