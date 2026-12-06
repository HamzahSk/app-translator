package com.rocat.translator

import android.content.Context
import android.widget.ArrayAdapter
import android.widget.Filter

/** Read-only menus always expose the complete catalog, including Auto-Detect. */
internal class LanguageChoiceAdapter(context: Context, private val labels: List<String>) :
    ArrayAdapter<String>(context, R.layout.item_language, labels) {
    private val allChoices = object : Filter() {
        override fun performFiltering(constraint: CharSequence?): FilterResults = FilterResults().apply {
            values = labels
            count = labels.size
        }
        override fun publishResults(constraint: CharSequence?, results: FilterResults?) = notifyDataSetChanged()
        override fun convertResultToString(resultValue: Any?): CharSequence = resultValue?.toString().orEmpty()
    }
    override fun getFilter(): Filter = allChoices
}
