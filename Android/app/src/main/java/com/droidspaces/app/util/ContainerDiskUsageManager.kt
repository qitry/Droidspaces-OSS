package com.droidspaces.app.util

/** Space in the image filesystem. The host can keep rootfs.img blocks after a guest deletion. */
object ContainerDiskUsageManager {

    data class DiskUsage(val usedBytes: Long, val totalBytes: Long)

    /** Last measured value per image path - lets a re-opened screen paint instantly. */
    private val lastKnown = HashMap<String, DiskUsage>()

    /** Last value measured for [imgPath] in this process, or null if never measured. */
    fun getCached(imgPath: String): DiskUsage? = synchronized(lastKnown) { lastKnown[imgPath] }

    fun forget(imgPath: String) = synchronized(lastKnown) { lastKnown.remove(imgPath) }

    suspend fun getUsage(container: ContainerInfo): DiskUsage? {
        val name = ContainerManager.sanitizeContainerName(container.name)
        if (!container.useSparseImage || !ValidationUtils.isSafeContainerName(name) || name == "." || name == "..") return null
        val mount = ContainerCommandBuilder.quote("${Constants.IMAGE_MOUNT_ROOT}/$name")
        val bb = Constants.BUSYBOX_BINARY_PATH
        // Pin the mount as the working directory. If a stop races the read, never
        // report the filesystem underneath the image as the container's capacity.
        val result = Root.read("cd $mount && $bb mountpoint -q . && $bb stat -f -c '%b %f %S' .")
        if (!result.isSuccess) return null

        val parts = result.out.singleOrNull()?.trim()?.split(' ') ?: return null
        if (parts.size != 3) return null
        val blocks = parts[0].toLongOrNull() ?: return null
        val free = parts[1].toLongOrNull() ?: return null
        val size = parts[2].toLongOrNull() ?: return null
        if (size <= 0 || blocks <= 0 || blocks > Long.MAX_VALUE / size || free !in 0L..blocks) return null

        // Like df, subtract all free blocks, including those reserved for root.
        return DiskUsage(usedBytes = (blocks - free) * size, totalBytes = blocks * size).also {
            synchronized(lastKnown) { lastKnown[container.rootfsPath] = it }
        }
    }
}
