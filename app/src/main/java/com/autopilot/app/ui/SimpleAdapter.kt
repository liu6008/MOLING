package com.autopilot.app.ui

import android.view.View
import android.view.ViewGroup
import androidx.recyclerview.widget.RecyclerView

class SimpleAdapter<T>(
    private val items: MutableList<T>,
    private val binder: (View, T, Int) -> Unit
) : RecyclerView.Adapter<SimpleAdapter.VH>() {

    class VH(val view: View) : RecyclerView.ViewHolder(view)

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): VH {
        val v = androidx.constraintlayout.widget.ConstraintLayout(parent.context)
        v.layoutParams = RecyclerView.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        return VH(v)
    }

    override fun onBindViewHolder(holder: VH, position: Int) {
        (holder.view as ViewGroup).removeAllViews()
        binder(holder.view, items[position], position)
    }

    override fun getItemCount(): Int = items.size

    fun refresh(newList: List<T>) {
        items.clear(); items.addAll(newList); notifyDataSetChanged()
    }
}
