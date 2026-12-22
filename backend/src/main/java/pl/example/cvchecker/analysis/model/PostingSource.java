package pl.example.cvchecker.analysis.model;

/** Where the posting text used by an analysis came from (docs/API.md §4). */
public enum PostingSource {
    PASTED, JSON_LD, STATIC_HTML, RENDERED_HTML
}
