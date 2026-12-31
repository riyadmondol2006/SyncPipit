package com.riyadm.syncpipit.sync.run

import com.riyadm.syncpipit.core.contract.ActiveTransfer
import com.riyadm.syncpipit.core.contract.SyncPhase
import com.riyadm.syncpipit.core.contract.SyncState
import com.riyadm.syncpipit.core.contract.TransferProgress
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update

/** Translates the steps of a run into the live [SyncState]. Safe to call from several transfers at once. */
internal class RunProgress(private val state: MutableStateFlow<SyncState>) {
    /** Bytes of finished transfers; [SyncState.bytesDone] adds what the running ones have done so far. */
    private val finished = java.util.concurrent.atomic.AtomicLong()

    fun phase(phase: SyncPhase) = state.update { if (it.phase == SyncPhase.CANCELLING) it else it.copy(phase = phase) }

    fun total(files: Int, bytes: Long) {
        finished.set(0)
        state.update { it.copy(filesDone = 0, filesTotal = files, bytesDone = 0, bytesTotal = bytes) }
    }

    fun transferStarted(path: String, upload: Boolean, size: Long) = change { it + ActiveTransfer(path, upload, 0, size.coerceAtLeast(0), 0) }

    fun transferring(path: String, upload: Boolean, p: TransferProgress) = change { list ->
        list.map { if (it.path == path && it.upload == upload) it.copy(bytes = p.bytes, total = if (p.total > 0) p.total else it.total, bytesPerSecond = p.bytesPerSecond) else it }
    }

    /** Failed files count as handled too, so the bar still reaches its end. */
    fun transferEnded(path: String, upload: Boolean, size: Long) {
        finished.addAndGet(size.coerceAtLeast(0))
        change { list -> list.filterNot { it.path == path && it.upload == upload } }
        step()
    }

    fun step() = state.update { it.copy(filesDone = minOf(it.filesDone + 1, it.filesTotal)) }

    private fun change(edit: (List<ActiveTransfer>) -> List<ActiveTransfer>) = state.update {
        val active = edit(it.transfers)
        val bytes = finished.get() + active.sumOf { t -> t.bytes }
        it.copy(transfers = active, bytesDone = minOf(bytes, maxOf(it.bytesTotal, finished.get())), bytesPerSecond = active.sumOf { t -> t.bytesPerSecond })
    }
}
