package com.tuyen36.openmapwatch.om

import android.content.Context
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.BaseAdapter
import android.widget.ImageButton
import android.widget.TextView

/** Adapter cho danh sách vị trí đã lưu (★). */
class SavedPlacesAdapter(
    private val context: Context,
    private val onOpen: (SavedPlace) -> Unit,
    private val onRoute: (SavedPlace) -> Unit,
    private val onDelete: (SavedPlace) -> Unit,
) : BaseAdapter() {

    private var items: List<SavedPlace> = emptyList()

    fun submit(newItems: List<SavedPlace>) {
        items = newItems
        notifyDataSetChanged()
    }

    override fun getCount(): Int = items.size

    override fun getItem(position: Int): SavedPlace = items[position]

    override fun getItemId(position: Int): Long = position.toLong()

    override fun getView(position: Int, convertView: View?, parent: ViewGroup): View {
        val view = convertView
            ?: LayoutInflater.from(context).inflate(R.layout.item_saved_place, parent, false)
        val item = items[position]
        view.findViewById<TextView>(R.id.saved_item_title).text = item.displayTitle
        view.findViewById<TextView>(R.id.saved_item_details).text = item.details
        view.setOnClickListener { onOpen(item) }
        view.findViewById<ImageButton>(R.id.saved_item_route).setOnClickListener { onRoute(item) }
        view.findViewById<ImageButton>(R.id.saved_item_delete).setOnClickListener { onDelete(item) }
        return view
    }
}
