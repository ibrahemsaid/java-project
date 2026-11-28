package com.inventory.controller;

import com.inventory.dao.CategoryDao;
import com.inventory.dao.ProductDao;
import com.inventory.dao.ReportDao;
import com.inventory.dao.SaleDao;
import com.inventory.dao.SaleItemDao;
import com.inventory.dao.StockMovementDao;
import com.inventory.dao.UserDao;
import com.inventory.model.Product;
import com.inventory.model.User;
import com.inventory.service.CategoryService;
import com.inventory.service.ProductService;
import com.inventory.service.ReportService;
import com.inventory.service.SaleService;
import com.inventory.service.UserService;
import javafx.application.Platform;
import javafx.fxml.FXMLLoader;
import javafx.scene.Parent;
import javafx.scene.Scene;
import javafx.scene.control.Button;
import javafx.scene.control.Hyperlink;
import javafx.scene.control.Label;
import javafx.scene.control.PasswordField;
import javafx.scene.control.TextField;
import javafx.stage.Stage;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.security.GeneralSecurityException;
import java.sql.SQLException;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

public final class RegistrationUiTest {
    @AfterAll
    static void stopJavaFx() {
        Platform.exit();
    }

    @Test
    void asyncLoginAndRegistrationPreserveNavigationAndRestoreUiState() throws Exception {
        CountDownLatch toolkitStarted = new CountDownLatch(1);
        Platform.startup(toolkitStarted::countDown);
        require(toolkitStarted.await(10, TimeUnit.SECONDS),
                "JavaFX toolkit should start.");

        ControlledTaskExecutor executor = new ControlledTaskExecutor();
        CountingUserService userService =
                new CountingUserService(new InMemoryUserDao());
        CountDownLatch dashboardRefreshAttempted = new CountDownLatch(1);
        AtomicInteger dashboardRefreshCalls = new AtomicInteger();
        AtomicReference<Stage> stageReference = new AtomicReference<>();
        ControlledTaskExecutor.runOnFxAndWait(() -> {
            Stage stage = new Stage();
            try {
                stage.setScene(new Scene(
                        loadLogin(
                                userService,
                                executor,
                                dashboardRefreshAttempted,
                                dashboardRefreshCalls),
                        480,
                        560));
                stageReference.set(stage);
            } catch (IOException exception) {
                throw new AssertionError("Login view could not be loaded.", exception);
            }
        });
        Stage stage = stageReference.get();

        ControlledTaskExecutor.runOnFxAndWait(() -> {
            Parent loginRoot = stage.getScene().getRoot();
            ((Hyperlink) loginRoot.lookup("#registerLink")).fire();
            Parent registerRoot = stage.getScene().getRoot();
            require(registerRoot.lookup("#confirmPasswordField") instanceof PasswordField,
                    "Login navigates to registration.");
            ((Button) registerRoot.lookup("#backToLoginButton")).fire();
            require(stage.getScene().getRoot().lookup("#loginButton") instanceof Button,
                    "Back returns to Login without authenticating.");
            require(userService.authenticationCalls.get() == 0,
                    "Navigation does not authenticate.");
        });

        ControlledTaskExecutor.runOnFxAndWait(() -> {
            ((Hyperlink) stage.getScene().getRoot().lookup("#registerLink")).fire();
            Parent registerRoot = stage.getScene().getRoot();
            fillRegistration(registerRoot);
            userService.failNextRegistration.set(true);
            Button submit = (Button) registerRoot.lookup("#registerButton");
            submit.fire();
            submit.fire();
            require(submit.isDisabled(),
                    "Registration submit is disabled while work is running.");
        });
        require(executor.pendingCount() == 1,
                "Duplicate registration submission queues only one task.");
        executor.runNextAndWait();
        ControlledTaskExecutor.runOnFxAndWait(() -> {
            Parent registerRoot = stage.getScene().getRoot();
            require(registerRoot.lookup("#registerButton") instanceof Button
                            && !((Button) registerRoot.lookup("#registerButton")).isDisabled(),
                    "Registration controls are restored after failure.");
            require("Unable to create your account right now. Please try again later."
                            .equals(((Label) registerRoot.lookup("#feedbackLabel")).getText()),
                    "Registration failure displays safe feedback.");
        });

        ControlledTaskExecutor.runOnFxAndWait(() -> {
            fillRegistration(stage.getScene().getRoot());
            ((Button) stage.getScene().getRoot().lookup("#registerButton")).fire();
        });
        require(executor.pendingCount() == 1,
                "Registration executes as one background task.");
        executor.runNextAndWait();
        ControlledTaskExecutor.runOnFxAndWait(() -> {
            Parent loginRoot = stage.getScene().getRoot();
            require(loginRoot.lookup("#loginButton") instanceof Button,
                    "Successful registration returns to Login.");
            require("test_user".equals(
                            ((TextField) loginRoot.lookup("#usernameField")).getText()),
                    "Registration carries the username to Login.");
            require(((PasswordField) loginRoot.lookup("#passwordField")).getText().isEmpty(),
                    "Registration clears password fields.");
            require("Account created. Sign in with your new credentials.".equals(
                            ((Label) loginRoot.lookup("#feedbackLabel")).getText()),
                    "Login shows registration success feedback.");
            require(userService.authenticationCalls.get() == 0,
                    "Registration does not automatically authenticate.");
        });

        ControlledTaskExecutor.runOnFxAndWait(() -> {
            Parent loginRoot = stage.getScene().getRoot();
            ((PasswordField) loginRoot.lookup("#passwordField")).setText("wrong-password");
            Button submit = (Button) loginRoot.lookup("#loginButton");
            submit.fire();
            submit.fire();
            require(submit.isDisabled(), "Login submit is disabled while work is running.");
        });
        require(executor.pendingCount() == 1,
                "Duplicate login submission queues only one task.");
        executor.runNextAndWait();
        ControlledTaskExecutor.runOnFxAndWait(() -> {
            Parent loginRoot = stage.getScene().getRoot();
            require("Invalid username or password.".equals(
                            ((Label) loginRoot.lookup("#feedbackLabel")).getText()),
                    "Failed login uses generic credential feedback.");
            require(!((Button) loginRoot.lookup("#loginButton")).isDisabled(),
                    "Login controls are restored after failure.");
            ((PasswordField) loginRoot.lookup("#passwordField"))
                    .setText("Ui-Test-Password-21!");
            ((Button) loginRoot.lookup("#loginButton")).fire();
        });
        require(executor.pendingCount() == 1,
                "Valid login is submitted as a background task.");
        executor.runNextAndWait();
        ControlledTaskExecutor.runOnFxAndWait(() ->
                require(stage.getScene().getRoot().lookup("#categoriesButton") instanceof Button,
                        "Successful login opens the authenticated application."));
        require(dashboardRefreshAttempted.await(5, TimeUnit.SECONDS)
                        && dashboardRefreshCalls.get() == 1,
                "Registration UI login Dashboard refresh stops before DAO access.");

        require(userService.registrationCalls.get() == 2,
                "Only the failed and successful registration attempts ran.");
        require(userService.authenticationCalls.get() == 2,
                "Only the failed and successful login attempts ran.");
        require(!userService.registrationOnFxThread.get(),
                "Registration work never runs on the JavaFX Application Thread.");
        require(!userService.authenticationOnFxThread.get(),
                "Authentication work never runs on the JavaFX Application Thread.");
        ControlledTaskExecutor.runOnFxAndWait(stage::close);
    }

    private static void fillRegistration(Parent root) {
        ((TextField) root.lookup("#usernameField")).setText("test_user");
        ((PasswordField) root.lookup("#passwordField")).setText("Ui-Test-Password-21!");
        ((PasswordField) root.lookup("#confirmPasswordField"))
                .setText("Ui-Test-Password-21!");
    }

    private static Parent loadLogin(
            UserService userService,
            Executor executor,
            CountDownLatch dashboardRefreshAttempted,
            AtomicInteger dashboardRefreshCalls)
            throws IOException {
        CategoryDao categoryDao = new CategoryDao();
        ProductDao productDao = new ProductDao();
        SaleDao saleDao = new SaleDao();
        SaleItemDao saleItemDao = new SaleItemDao();
        StockMovementDao stockMovementDao = new StockMovementDao();
        CategoryService categoryService = new CategoryService(categoryDao);
        ProductService productService =
                new ProductService(productDao, categoryDao, stockMovementDao) {
                    @Override
                    public List<Product> getAllProducts() throws SQLException {
                        dashboardRefreshCalls.incrementAndGet();
                        dashboardRefreshAttempted.countDown();
                        throw new SQLException(
                                "Dashboard refresh is isolated from DAOs in this UI test.");
                    }
                };
        SaleService saleService =
                new SaleService(productDao, saleDao, saleItemDao, stockMovementDao);
        FXMLLoader loader = new FXMLLoader(
                RegistrationUiTest.class.getResource("/com/inventory/view/login-view.fxml"));
        loader.setControllerFactory(controllerType -> {
            if (controllerType == LoginController.class) {
                return new LoginController(
                        userService,
                        categoryService,
                        productService,
                        saleService,
                        saleDao,
                        saleItemDao,
                        new ReportService(new ReportDao()),
                        executor);
            }
            throw new IllegalStateException(
                    "No controller factory is configured for " + controllerType.getName());
        });
        Parent root = loader.load();
        root.getStylesheets().add(
                RegistrationUiTest.class.getResource("/com/inventory/css/login.css")
                        .toExternalForm());
        return root;
    }

    private static void require(boolean condition, String message) {
        if (!condition) {
            throw new AssertionError(message);
        }
    }

    private static final class CountingUserService extends UserService {
        private final AtomicInteger authenticationCalls = new AtomicInteger();
        private final AtomicInteger registrationCalls = new AtomicInteger();
        private final AtomicBoolean authenticationOnFxThread = new AtomicBoolean();
        private final AtomicBoolean registrationOnFxThread = new AtomicBoolean();
        private final AtomicBoolean failNextRegistration = new AtomicBoolean();

        private CountingUserService(UserDao userDao) {
            super(userDao);
        }

        @Override
        public Optional<User> authenticate(String username, char[] password)
                throws SQLException, GeneralSecurityException {
            authenticationCalls.incrementAndGet();
            authenticationOnFxThread.set(Platform.isFxApplicationThread());
            return super.authenticate(username, password);
        }

        @Override
        public User registerUser(String username, char[] password, char[] confirmation)
                throws SQLException, GeneralSecurityException {
            registrationCalls.incrementAndGet();
            registrationOnFxThread.set(Platform.isFxApplicationThread());
            if (failNextRegistration.getAndSet(false)) {
                throw new SQLException("Intentional registration failure.");
            }
            return super.registerUser(username, password, confirmation);
        }
    }

    private static final class InMemoryUserDao extends UserDao {
        private final Map<String, User> users = new HashMap<>();
        private long nextId = 1;

        @Override
        public Optional<User> findByUsername(String username) {
            return users.values().stream()
                    .filter(user -> user.getUsername().equalsIgnoreCase(username))
                    .findFirst();
        }

        @Override
        public User saveRegisteredUser(String username, String passwordHash) {
            User user = new User(nextId++, username, passwordHash, "USER", null);
            users.put(username, user);
            return user;
        }
    }
}
