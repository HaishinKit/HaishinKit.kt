package com.haishinkit.screen

/**
 * A container that lays out and draws child screen objects.
 */
@Suppress("UNUSED")
open class ScreenObjectContainer(
    id: String? = null,
) : ScreenObject(id) {
    override val type: String = TYPE

    /**
     * The number of direct children in this container.
     */
    val childCounts: Int
        get() = children.size

    override var parent: ScreenObjectContainer? = null
        set(value) {
            children.forEach {
                (root as? Screen)?.unbind(it)
            }
            field = value
            children.forEach {
                (root as? Screen)?.bind(it)
            }
        }

    override var shouldInvalidateLayout: Boolean
        get() = super.shouldInvalidateLayout or children.any { it.shouldInvalidateLayout }
        set(value) {
            super.shouldInvalidateLayout = value
        }

    override var elements: Map<String, String>
        get() = emptyMap()
        set(value) {}

    private val children = mutableListOf<ScreenObject>()

    /**
     * Change the z order of the child so it's on top of all other children.
     */
    open fun bringChildToFront(child: ScreenObject) {
        val index = children.indexOf(child)
        if (0 < index) {
            children.removeAt(index)
            children.add(0, child)
            invalidateLayout()
        }
    }

    /**
     * Change the z order of the child so it's on bottom of all other children.
     */
    open fun sendChildToBack(child: ScreenObject) {
        val index = children.indexOf(child)
        if (0 < index) {
            children.removeAt(index)
            children.add(child)
            invalidateLayout()
        }
    }

    /**
     * Adds a child and invalidates the layout. A `null` child is ignored.
     *
     * @throws IllegalArgumentException If the child already has a parent or is this container.
     */
    open fun addChild(child: ScreenObject?) {
        val child = child ?: return
        if (child.parent != null || child == this) {
            throw IllegalArgumentException()
        }
        child.parent = this
        children.add(child)
        invalidateLayout()
    }

    /**
     * Removes a direct child and invalidates the layout. Ignores `null` and objects owned by other containers.
     */
    open fun removeChild(child: ScreenObject?) {
        val child = child ?: return
        if (child.parent != this) {
            return
        }
        children.remove(child)
        child.parent = null
        invalidateLayout()
    }

    override fun findById(id: String): ScreenObject? {
        if (this.id == id) {
            return this
        }
        for (child in children) {
            val result = child.findById(id)
            if (result != null) {
                return result
            }
        }
        return null
    }

    /**
     * Replaces this container's children with the supplied container's children and invalidates the layout.
     */
    open fun transition(screenObjectContainer: ScreenObjectContainer) {
        for (i in children.size - 1 downTo 0) {
            children[i].parent = null
        }
        children.clear()
        for (child in screenObjectContainer.children) {
            child.parent = this
            children.add(child)
        }
        invalidateLayout()
    }

    override fun layout(renderer: Renderer) {
        val left = bounds.left
        val top = bounds.top
        val right = bounds.right
        val bottom = bounds.bottom
        getBounds(bounds)
        val invalidateChildren = super.shouldInvalidateLayout || left != bounds.left || top != bounds.top || right != bounds.right || bottom != bounds.bottom
        children.forEach {
            if (it.shouldInvalidateLayout || invalidateChildren) {
                it.layout(renderer)
            }
        }
        shouldInvalidateLayout = false
    }

    override fun draw(renderer: Renderer) {
        if (!isVisible) return
        children.forEach {
            if (it.isVisible) {
                it.draw(renderer)
            }
        }
    }

    override fun invalidateLayout() {
        super.invalidateLayout()
        children.forEach {
            it.invalidateLayout()
        }
    }

    /**
     * Removes all children and detaches their screen bindings.
     */
    open fun dispose() {
        for (i in children.size - 1 downTo 0) {
            removeChild(children[i])
        }
        children.clear()
    }

    /** Returns a snapshot of the direct children in drawing order. */
    open fun getChildren(): List<ScreenObject> {
        return children.toList()
    }

    /** Finds descendants of the requested type, including nested containers. */
    open fun <T : ScreenObject> findByClass(clazz: Class<T>): List<T> {
        val objects =
            children
                .mapNotNull {
                    try {
                        clazz.cast(it)
                    } catch (e: Exception) {
                        return@mapNotNull null
                    }
                }

        return objects +
            children
                .filterIsInstance<ScreenObjectContainer>()
                .flatMap { it.findByClass(clazz) }
    }

    companion object {
        const val TYPE: String = "container"
    }
}
