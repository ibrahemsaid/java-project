package com.inventory.controller;

import com.inventory.dao.UserDao;
import com.inventory.model.UserSummary;
import com.inventory.service.UserService;
import javafx.application.Platform;
import javafx.fxml.FXMLLoader;
import javafx.scene.Parent;
import javafx.scene.control.Button;
import javafx.scene.control.ComboBox;
import javafx.scene.control.Label;
import javafx.scene.control.TableView;
import javafx.scene.control.TextField;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.sql.SQLException;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Queue;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

final class UserControllerLatestRequestTest {
    private static final AuthenticatedSession ADMIN =
            new AuthenticatedSession(1, "admin", "ADMIN");

    @BeforeAll
    static void startJavaFx() throws InterruptedException {
        CountDownLatch started = new CountDownLatch(1);
        Platform.startup(started::countDown);
        assertTrue(started.await(10, TimeUnit.SECONDS));
    }

    @AfterAll
    static void stopJavaFx() {
        Platform.exit();
    }

    @Test
    void latestSearchFilterAndPageRequestsWinAfterSlowAndFailedRequests()
            throws Exception {
        ControlledTaskExecutor executor = new ControlledTaskExecutor();
        BlockingUserService service = new BlockingUserService();
        AtomicReference<Parent> rootReference = new AtomicReference<>();
        runFx(() -> {
            try {
                rootReference.set(loadUsers(service, executor));
            } catch (IOException exception) {
                throw new AssertionError("Users view could not be loaded.", exception);
            }
        });
        Parent root = rootReference.get();
        TextField search = (TextField) root.lookup("#searchField");
        @SuppressWarnings("unchecked")
        ComboBox<String> role = (ComboBox<String>) root.lookup("#roleFilter");
        TableView<?> table = (TableView<?>) root.lookup("#userTable");
        Label status = (Label) root.lookup("#statusLabel");

        executor.runNextAndWait();
        assertEquals("60 users", fxText(status));

        Gate searchGate = new Gate(false);
        service.blockNext(searchGate);
        runFx(() -> search.setText("slow-search"));
        Thread slowSearch = executor.startNext();
        assertTrue(searchGate.started.await(10, TimeUnit.SECONDS));
        runFx(() -> search.setText("latest-search"));
        searchGate.release.countDown();
        finishWorker(slowSearch);
        executor.runNextAndWait();
        assertEquals("latest-search:ALL:1", firstUsername(table));
        assertEquals("60 users", fxText(status));

        Gate filterGate = new Gate(false);
        service.blockNext(filterGate);
        runFx(() -> search.setText("filter-query"));
        Thread filterRequest = executor.startNext();
        assertTrue(filterGate.started.await(10, TimeUnit.SECONDS));
        runFx(() -> {
            role.getSelectionModel().select("USER");
            role.fireEvent(new javafx.event.ActionEvent(role, role));
        });
        filterGate.release.countDown();
        finishWorker(filterRequest);
        executor.runNextAndWait();
        assertEquals("filter-query:USER:1", firstUsername(table));

        Gate pageGate = new Gate(false);
        service.blockNext(pageGate);
        runFx(() -> nextPage(root).fire());
        Thread pageTwo = executor.startNext();
        assertTrue(pageGate.started.await(10, TimeUnit.SECONDS));
        runFx(() -> nextPage(root).fire());
        pageGate.release.countDown();
        finishWorker(pageTwo);
        executor.runNextAndWait();
        assertEquals("filter-query:USER:3", firstUsername(table));

        Gate failedGate = new Gate(true);
        service.blockNext(failedGate);
        runFx(() -> search.setText("stale-failure"));
        Thread failedRequest = executor.startNext();
        assertTrue(failedGate.started.await(10, TimeUnit.SECONDS));
        runFx(() -> search.setText("final-query"));
        failedGate.release.countDown();
        finishWorker(failedRequest);
        executor.runNextAndWait();

        assertEquals("final-query:USER:1", firstUsername(table));
        assertEquals("60 users", fxText(status));
        assertTrue(service.requests.size() >= 9);
    }

    private static Parent loadUsers(
            BlockingUserService service,
            ControlledTaskExecutor executor) throws IOException {
        FXMLLoader loader = new FXMLLoader(
                UserControllerLatestRequestTest.class.getResource(
                        "/com/inventory/view/users-view.fxml"));
        loader.setControllerFactory(type -> {
            if (type == UserController.class) {
                return new UserController(service, ADMIN, executor);
            }
            throw new IllegalStateException("Unexpected controller: " + type.getName());
        });
        Parent root = loader.load();
        root.setUserData(loader.getController());
        return root;
    }

    private static Button nextPage(Parent root) {
        return root.lookupAll(".pagination").stream()
                .filter(node -> node instanceof javafx.scene.layout.HBox)
                .flatMap(node -> ((javafx.scene.layout.HBox) node)
                        .getChildren().stream())
                .filter(node -> node instanceof Button button
                        && "Next".equals(button.getText()))
                .map(Button.class::cast)
                .findFirst()
                .orElseThrow();
    }

    private static String firstUsername(TableView<?> table) throws InterruptedException {
        AtomicReference<String> result = new AtomicReference<>();
        runFx(() -> {
            Object item = table.getItems().get(0);
            result.set(((UserSummary) item).username());
        });
        return result.get();
    }

    private static String fxText(Label label) throws InterruptedException {
        AtomicReference<String> result = new AtomicReference<>();
        runFx(() -> result.set(label.getText()));
        return result.get();
    }

    private static void runFx(Runnable action) throws InterruptedException {
        ControlledTaskExecutor.runOnFxAndWait(action);
    }

    private static void finishWorker(Thread worker) throws InterruptedException {
        worker.join(TimeUnit.SECONDS.toMillis(10));
        assertTrue(!worker.isAlive(), "The controlled background task should finish.");
        runFx(() -> {});
    }

    private record Request(String query, UserDao.RoleFilter role, int page) {
    }

    private static final class Gate {
        private final CountDownLatch started = new CountDownLatch(1);
        private final CountDownLatch release = new CountDownLatch(1);
        private final boolean fail;

        private Gate(boolean fail) {
            this.fail = fail;
        }
    }

    private static final class BlockingUserService extends UserService {
        private final Queue<Request> requests = new ConcurrentLinkedQueue<>();
        private volatile Gate nextGate;

        private BlockingUserService() {
            super(new UserDao());
        }

        private void blockNext(Gate gate) {
            nextGate = gate;
        }

        @Override
        public UserDao.UserPageResult getUsers(
                AuthenticatedSession session,
                String query,
                UserDao.RoleFilter roleFilter,
                int page,
                int pageSize) throws SQLException {
            requests.add(new Request(query, roleFilter, page));
            Gate gate = nextGate;
            nextGate = null;
            if (gate != null) {
                gate.started.countDown();
                try {
                    if (!gate.release.await(10, TimeUnit.SECONDS)) {
                        throw new SQLException("Test gate timed out.");
                    }
                } catch (InterruptedException exception) {
                    Thread.currentThread().interrupt();
                    throw new SQLException("Test gate interrupted.", exception);
                }
                if (gate.fail) {
                    throw new SQLException("Intentional stale request failure.");
                }
            }
            String username = query + ":" + roleFilter.name() + ":" + page;
            return new UserDao.UserPageResult(
                    List.of(new UserSummary(
                            page, username, roleFilter.name(),
                            LocalDateTime.of(2026, 11, 28, 10, 0))),
                    60);
        }
    }
}
