package org.example.careeragent.search;

import java.util.List;
import org.example.careeragent.search.SearchModels.*;

public interface WebSearch {
    default void requireAvailable() {}
    List<SearchHit> search(String query);
    Page read(String url);
}
