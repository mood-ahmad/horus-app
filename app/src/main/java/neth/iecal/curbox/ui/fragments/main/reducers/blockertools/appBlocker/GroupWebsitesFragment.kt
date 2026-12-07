package neth.iecal.curbox.ui.fragments.main.reducers.blockertools.appBlocker

import android.net.Uri
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.EditorInfo
import android.widget.ImageButton
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.view.isVisible
import androidx.fragment.app.Fragment
import androidx.fragment.app.activityViewModels
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.RecyclerView
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import neth.iecal.curbox.R
import neth.iecal.curbox.databinding.FragmentGroupWebsitesBinding
import neth.iecal.curbox.utils.KeywordFileCodec
import java.io.BufferedReader
import java.io.BufferedWriter
import java.io.InputStreamReader
import java.io.OutputStreamWriter

/**
 * The websites of the app group being created or edited. They live in the view model until the
 * group is saved, so backing out of the editor without pressing done changes nothing.
 */
class GroupWebsitesFragment : Fragment() {

    companion object {
        private const val FILE_BUFFER_SIZE = 64 * 1024
    }

    private var _binding: FragmentGroupWebsitesBinding? = null
    private val binding get() = _binding!!

    private val viewModel: AppBlockerSettingViewModel by activityViewModels()
    private val adapter = WebsiteAdapter()
    private val websites = linkedSetOf<String>()

    private val importLauncher = registerForActivityResult(ActivityResultContracts.GetContent()) { uri: Uri? ->
        uri?.let { importWebsitesFromFile(it) }
    }

    private val exportLauncher =
        registerForActivityResult(ActivityResultContracts.CreateDocument("text/plain")) { uri: Uri? ->
            uri?.let { exportWebsitesToFile(it) }
        }

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View {
        _binding = FragmentGroupWebsitesBinding.inflate(inflater, container, false)
        return binding.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        websites.addAll(viewModel.selectedKeywords)
        binding.rvWebsites.adapter = adapter
        refreshList()

        binding.btnAddWebsite.setOnClickListener { addTypedWebsite() }
        binding.etWebsite.setOnEditorActionListener { _, actionId, _ ->
            if (actionId != EditorInfo.IME_ACTION_DONE) return@setOnEditorActionListener false
            addTypedWebsite()
            true
        }
        binding.btnImportWebsites.setOnClickListener { importLauncher.launch("text/plain") }
        binding.btnExportWebsites.setOnClickListener { exportLauncher.launch("websites.txt") }
        binding.fabDone.setOnClickListener { keepAndClose() }
    }

    private fun addTypedWebsite() {
        val website = normalise(binding.etWebsite.text?.toString().orEmpty())
        if (website.isEmpty()) return
        if (websites.add(website)) {
            binding.etWebsite.setText("")
            refreshList()
        } else {
            binding.etWebsite.setText("")
        }
    }

    /** Keeps what the user typed usable: no spaces, no scheme, no trailing slash. */
    private fun normalise(raw: String): String = raw.trim()
        .removePrefix("https://")
        .removePrefix("http://")
        .trimEnd('/')
        .lowercase()

    private fun refreshList() {
        adapter.submitList(websites.toList())
        binding.tvWebsitesEmpty.isVisible = websites.isEmpty()
    }

    private fun keepAndClose() {
        viewModel.selectedKeywords = websites.toList()
        parentFragmentManager.popBackStack()
    }

    private fun importWebsitesFromFile(uri: Uri) {
        viewLifecycleOwner.lifecycleScope.launch {
            try {
                val existing = websites.toHashSet()
                val newWebsites = withContext(Dispatchers.IO) {
                    requireContext().contentResolver.openInputStream(uri)?.use { inputStream ->
                        BufferedReader(
                            InputStreamReader(inputStream, Charsets.UTF_8),
                            FILE_BUFFER_SIZE
                        ).use { reader ->
                            KeywordFileCodec.readNewKeywords(reader, existing)
                        }
                    } ?: throw IllegalStateException("Unable to open website file")
                }

                val addedCount = newWebsites.count { websites.add(normalise(it)) }
                refreshList()
                val message = if (addedCount > 0) {
                    getString(R.string.keyword_imported_count, addedCount)
                } else {
                    getString(R.string.keyword_no_new_import)
                }
                Toast.makeText(requireContext(), message, Toast.LENGTH_SHORT).show()
            } catch (e: Exception) {
                Toast.makeText(requireContext(), R.string.keyword_import_failed, Toast.LENGTH_SHORT).show()
            }
        }
    }

    private fun exportWebsitesToFile(uri: Uri) {
        viewLifecycleOwner.lifecycleScope.launch {
            try {
                val toWrite = websites.toList()
                withContext(Dispatchers.IO) {
                    requireContext().contentResolver.openOutputStream(uri)?.use { outputStream ->
                        BufferedWriter(
                            OutputStreamWriter(outputStream, Charsets.UTF_8),
                            FILE_BUFFER_SIZE
                        ).use { writer ->
                            KeywordFileCodec.writeKeywords(writer, toWrite)
                        }
                    } ?: throw IllegalStateException("Unable to open website file")
                }
                Toast.makeText(requireContext(), R.string.keyword_export_success, Toast.LENGTH_SHORT).show()
            } catch (e: Exception) {
                Toast.makeText(requireContext(), R.string.keyword_export_failed, Toast.LENGTH_SHORT).show()
            }
        }
    }

    private inner class WebsiteAdapter : RecyclerView.Adapter<WebsiteAdapter.ViewHolder>() {
        private var items = listOf<String>()

        fun submitList(newItems: List<String>) {
            items = newItems
            notifyDataSetChanged()
        }

        inner class ViewHolder(view: View) : RecyclerView.ViewHolder(view) {
            val tvKeyword: TextView = view.findViewById(R.id.tv_keyword)
            val btnRemove: ImageButton = view.findViewById(R.id.btn_remove)
        }

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): ViewHolder {
            val view = LayoutInflater.from(parent.context).inflate(R.layout.item_keyword, parent, false)
            return ViewHolder(view)
        }

        override fun onBindViewHolder(holder: ViewHolder, position: Int) {
            val website = items[position]
            holder.tvKeyword.text = website
            holder.btnRemove.setOnClickListener {
                val currentPosition = holder.adapterPosition
                if (currentPosition != RecyclerView.NO_POSITION) {
                    websites.remove(items[currentPosition])
                    refreshList()
                }
            }
        }

        override fun getItemCount() = items.size
    }

    override fun onDestroyView() {
        super.onDestroyView()
        _binding = null
    }
}
