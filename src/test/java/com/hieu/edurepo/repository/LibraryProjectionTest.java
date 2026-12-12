package com.hieu.edurepo.repository;

import com.hieu.edurepo.entity.*;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.data.jpa.test.autoconfigure.DataJpaTest;
import org.springframework.boot.jpa.test.autoconfigure.TestEntityManager;
import static org.assertj.core.api.Assertions.assertThat;

@DataJpaTest
class LibraryProjectionTest {
    @Autowired TestEntityManager em;
    @Autowired BookmarkRepository bookmarks;
    @Autowired CollectionItemRepository items;

    @Test
    void categoryProjectionDeduplicatesAndExcludesOtherUsersAndMissingCategories() {
        User owner = user("owner"), other = user("other");
        Category category = new Category();
        category.setName("Programming");
        em.persist(category);
        Category privateInterest = new Category();
        privateInterest.setName("Other interest");
        em.persist(privateInterest);
        bookmark(owner, document("one", category));
        bookmark(owner, document("two", category));
        bookmark(owner, document("uncategorized", null));
        bookmark(other, document("other user's interest", privateInterest));
        em.flush(); em.clear();
        assertThat(bookmarks.findCategoryIdsByUserId(owner.getId())).containsExactly(category.getId());
    }

    @Test
    void groupedCountsIncludeOnlyTheRequestedOwnersCollections() {
        User owner = user("owner"), other = user("other");
        Document doc1 = document("one", null), doc2 = document("two", null);
        DocumentCollection full = collection(owner, "full");
        collection(owner, "empty");
        DocumentCollection foreign = collection(other, "foreign");
        item(full, doc1); item(full, doc2); item(foreign, doc1);
        em.flush(); em.clear();
        var counts = items.countByOwnerId(owner.getId());
        assertThat(counts).hasSize(1);
        assertThat(counts.getFirst().getCollectionId()).isEqualTo(full.getId());
        assertThat(counts.getFirst().getItemCount()).isEqualTo(2L);
        assertThat(items.countByOwnerId(-1L)).isEmpty();
    }

    private User user(String name) {
        User u = new User(); u.setUsername(name); u.setEmail(name + "@example.test");
        u.setPassword("test-only"); return em.persist(u);
    }
    private Document document(String title, Category category) {
        Document d = new Document(); d.setTitle(title); d.setCategory(category); return em.persist(d);
    }
    private void bookmark(User owner, Document document) {
        Bookmark b = new Bookmark(); b.setUser(owner); b.setDocument(document); em.persist(b);
    }
    private DocumentCollection collection(User owner, String name) {
        DocumentCollection c = new DocumentCollection(); c.setOwner(owner); c.setName(name); return em.persist(c);
    }
    private void item(DocumentCollection collection, Document document) {
        CollectionItem i = new CollectionItem(); i.setCollection(collection); i.setDocument(document); em.persist(i);
    }
}
