package com.opennote.canvas.core

/** Per-object Last-Write-Wins resolver (SPEC-001 / SPEC-002). */
object LwwResolver {
    /**
     * Returns the winning object: higher `rev.clock` wins; on equal clocks the
     * lexicographically larger `rev.deviceId` wins. If both are equal, [local] is kept.
     */
    fun resolve(local: CanvasObject, remote: CanvasObject): CanvasObject =
        if (wins(remote.revision, local.revision)) remote else local

    fun resolveNullable(local: CanvasObject?, remote: CanvasObject): CanvasObject =
        if (local == null) remote else resolve(local, remote)

    fun resolveRevision(local: Revision, remote: Revision): Revision =
        if (wins(remote, local)) remote else local

    /** Compares revisions; positive when [a] is newer, negative when older, 0 when identical. */
    fun compare(a: Revision, b: Revision): Int {
        val clockCompare = a.clock.compareTo(b.clock)
        if (clockCompare != 0) return clockCompare
        return a.deviceId.compareTo(b.deviceId)
    }

    /** True if [candidate] should overwrite [current]. Equal revisions do not overwrite. */
    fun wins(candidate: Revision, current: Revision): Boolean = compare(candidate, current) > 0
}
