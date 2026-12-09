package com.logss.main.analysis;

import com.logss.main.analysis.NPlusOneDetector.NPlusOne;
import com.logss.main.analysis.NPlusOneDetector.TraceSpan;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class NPlusOneDetectorTest {
    private final NPlusOneDetector detector = new NPlusOneDetector(5);
    private long clock;

    @Test
    void lazyLoadingUnderAControllerIsALazyLoad() {
        // A lazy collection loads straight under the controller span; the repository call is a sibling.
        List<TraceSpan> spans = new ArrayList<>();
        spans.add(code("root", null, "GET /api/orders", null));
        spans.add(code("ctrl", "root", "OrderController.list", "OrderController.list"));
        spans.add(code("repo", "ctrl", "OrderRepository.findAll", "OrderRepository.findAll"));
        spans.add(db("all", "repo", "select o.id from orders o", 2.0));
        for (int i = 0; i < 6; i++) {
            spans.add(db("q" + i, "ctrl", "select i.id from order_item i where i.order_id=" + i, 1.5));
        }

        List<NPlusOne> found = detector.detect(spans);

        assertEquals(1, found.size(), "the findAll ran once and is not a repeat");
        NPlusOne nPlusOne = found.getFirst();
        assertEquals("lazy_load", nPlusOne.kind());
        assertEquals("N+1 query on order_item (6×)", nPlusOne.title());
        assertEquals(9.0, nPlusOne.totalMs());
        assertEquals("ctrl", nPlusOne.loopSpanId());
        assertEquals("GET /api/orders → OrderController.list", nPlusOne.location());
        assertNull(nPlusOne.caller());
        assertTrue(nPlusOne.suggestion().contains("JOIN FETCH"), nPlusOne.suggestion());
        assertEquals(List.of("q0", "q1", "q2", "q3", "q4", "q5"), nPlusOne.spanIds());
    }

    @Test
    void repositoryCalledInALoopNamesTheCall() {
        List<TraceSpan> spans = new ArrayList<>();
        spans.add(code("root", null, "Worker.run", "Worker.run"));
        for (int i = 0; i < 12; i++) {
            spans.add(code("r" + i, "root", "CustomerRepository.findById", "CustomerRepository.findById"));
            spans.add(db("q" + i, "r" + i, "select c.id, c.name from customer c where c.id=?", 1.0));
        }

        NPlusOne nPlusOne = detector.detect(spans).getFirst();

        assertEquals("repository_loop", nPlusOne.kind());
        assertEquals("CustomerRepository.findById", nPlusOne.caller());
        assertEquals("root", nPlusOne.loopSpanId());
        assertEquals(12, nPlusOne.count());
        assertTrue(nPlusOne.suggestion().contains("findAllById"), nPlusOne.suggestion());
    }

    @Test
    void selectBeforeSaveIsExplainedAsMerge() {
        List<TraceSpan> spans = new ArrayList<>();
        spans.add(code("root", null, "Worker.run", "Worker.run"));
        for (int i = 0; i < 6; i++) {
            spans.add(code("s" + i, "root", "InvocationRepository.saveAndFlush", "InvocationRepository.saveAndFlush"));
            spans.add(db("q" + i, "s" + i, "select i.id from invocation i where i.id=?", 1.0));
        }

        NPlusOne nPlusOne = detector.detect(spans).getFirst();

        assertEquals("select_before_save", nPlusOne.kind());
        assertEquals("Extra SELECT before each save on invocation (6×)", nPlusOne.title());
        assertTrue(nPlusOne.suggestion().contains("Persistable#isNew()"));
    }

    @Test
    void insertsOneByOneAreAWriteLoop() {
        List<TraceSpan> spans = new ArrayList<>();
        spans.add(code("root", null, "POST /api/orders", null));
        for (int i = 0; i < 8; i++) {
            spans.add(db("q" + i, "root", "insert into order_item (order_id, sku) values (?, ?)", 0.5));
        }

        NPlusOne nPlusOne = detector.detect(spans).getFirst();

        assertEquals("write_loop", nPlusOne.kind());
        assertEquals("INSERT", nPlusOne.operation());
        assertEquals("N+1 insert into order_item (8×)", nPlusOne.title());
        assertTrue(nPlusOne.suggestion().contains("batch_size"));
    }

    @Test
    void fewRepeatsAndNonDataStatementsAreIgnored() {
        List<TraceSpan> spans = new ArrayList<>();
        spans.add(code("root", null, "GET /api/orders", null));
        for (int i = 0; i < 4; i++) {
            spans.add(db("q" + i, "root", "select o.id from orders o where o.id=?", 1.0));
        }
        for (int i = 0; i < 10; i++) {
            spans.add(db("c" + i, "root", "commit", 0.1));
        }

        assertTrue(detector.detect(spans).isEmpty());
    }

    @Test
    void biggestCostComesFirstAndInListsCountAsOneStatement() {
        List<TraceSpan> spans = new ArrayList<>();
        spans.add(code("root", null, "GET /api/report", null));
        for (int i = 0; i < 5; i++) {
            spans.add(db("a" + i, "root", "select * from tag t where t.id in (" + "1, ".repeat(i) + "2)", 1.0));
            spans.add(db("b" + i, "root", "select * from price p where p.sku=?", 10.0));
        }

        List<NPlusOne> found = detector.detect(spans);

        assertEquals(List.of("price", "tag"), found.stream().map(NPlusOne::table).toList());
    }

    private TraceSpan code(String id, String parent, String name, String function) {
        return new TraceSpan(id, parent, name, "code", clock++, 0, function, null, null, null);
    }

    private TraceSpan db(String id, String parent, String sql, double ms) {
        return new TraceSpan(id, parent, "SELECT shop", "db", clock++, ms, null, null, null, sql);
    }
}
