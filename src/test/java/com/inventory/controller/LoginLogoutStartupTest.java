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
import javafx.scene.control.Label;
import javafx.scene.control.PasswordField;
import javafx.scene.control.TextField;
import javafx.stage.Stage;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.security.GeneralSecurityException;
import java.sql.SQLException;
import java.util.Optional;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

public final class LoginLogoutStartupTest {
    @AfterAll
    static void stopJavaFx() {
        Platform.exit();
    }

    @Test
    void loginValidationLoadingLogoutAndRepeatedLogoutRemainReliable() throws Exception {
        CountDownLatch toolkitStarted = new CountDownLatch(1);
        Platform.startup(toolkitStarted::countDown);
        require(toolkitStarted.await(10, TimeUnit.SECONDS),
                "JavaFX toolkit should start.");

        for (String role : new String[]{"USER", "ADMIN"}) {
            ControlledTaskExecutor executor = new ControlledTaskExecutor();
            CountingUserService userService = new CountingUserService(role);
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
                Button login = (Button) loginRoot.lookup("#loginButton");
                login.fire();
                require("Enter your username.".equals(
                                ((Label) loginRoot.lookup("#feedbackLabel")).getText()),
                        "Empty username is rejected before authentication.");

                TextField username = (TextField) loginRoot.lookup("#usernameField");
                username.setText("phase_one_user");
                login.fire();
                require("Enter your password.".equals(
                                ((Label) loginRoot.lookup("#feedbackLabel")).getText()),
                        "Empty password is rejected before authentication.");

                PasswordField password =
                        (PasswordField) loginRoot.lookup("#passwordField");
                password.setText("Wrong-Password-21!");
                login.fire();
                login.fire();
                require(login.isDisabled(),
                        "Duplicate login submissions show a loading state.");
                require("Signing in...".equals(
                                ((Label) loginRoot.lookup("#feedbackLabel")).getText()),
                        "Login displays an active loading status.");
            });

            require(executor.pendingCount() == 1,
                    "Duplicate login submission queues only one task.");
            userService.invalidPassword = true;
            executor.runNextAndWait();

            ControlledTaskExecutor.runOnFxAndWait(() -> {
                Parent loginRoot = stage.getScene().getRoot();
                require("Invalid username or password.".equals(
                                ((Label) loginRoot.lookup("#feedbackLabel")).getText()),
                        "Failed login uses generic credential feedback.");
                require(!((Button) loginRoot.lookup("#loginButton")).isDisabled(),
                        "Login controls are re-enabled after failure.");
                require(((PasswordField) loginRoot.lookup("#passwordField"))
                                .getText().isEmpty(),
                        "Failed login clears the password field.");
            });
            require(passwordArrayWasCleared(userService),
                    "Invalid credential authentication clears the temporary password array.");

            ControlledTaskExecutor.runOnFxAndWait(() -> {
                TextField username =
                        (TextField) stage.getScene().getRoot().lookup("#usernameField");
                PasswordField password =
                        (PasswordField) stage.getScene().getRoot().lookup("#passwordField");
                username.setText("phase_one_user");
                password.setText("Task-Failure-Password-21!");
                ((Button) stage.getScene().getRoot().lookup("#loginButton")).fire();
            });
            require(executor.pendingCount() == 1,
                    "Authentication failure is submitted as one background task.");
            userService.authenticationFailure = true;
            executor.runNextAndWait();

            ControlledTaskExecutor.runOnFxAndWait(() -> {
                Parent loginRoot = stage.getScene().getRoot();
                require("Unable to sign in right now. Please try again later.".equals(
                                ((Label) loginRoot.lookup("#feedbackLabel")).getText()),
                        "Authentication exceptions use safe user-facing feedback.");
                require(!((Button) loginRoot.lookup("#loginButton")).isDisabled(),
                        "Login button is re-enabled after task failure.");
                require(((PasswordField) loginRoot.lookup("#passwordField"))
                                .getText().isEmpty(),
                        "Task failure clears the password field.");
                require(loginRoot.lookup("#loginButton") instanceof Button,
                        "Task failure leaves the unauthenticated login view installed.");
            });
            require(passwordArrayWasCleared(userService),
                    "Authentication task failure clears the temporary password array.");

            ControlledTaskExecutor.runOnFxAndWait(() -> {
                TextField username =
                        (TextField) stage.getScene().getRoot().lookup("#usernameField");
                PasswordField password =
                        (PasswordField) stage.getScene().getRoot().lookup("#passwordField");
                username.setText("phase_one_user");
                password.setText("Valid-Password-21!");
                userService.authenticationFailure = false;
                userService.invalidPassword = false;
                ((Button) stage.getScene().getRoot().lookup("#loginButton")).fire();
            });
            require(executor.pendingCount() == 1,
                    "Valid login is submitted once.");
            executor.runNextAndWait();

            AtomicReference<MainController> mainController =
                    new AtomicReference<>();
            AtomicReference<Parent> oldMainRoot = new AtomicReference<>();
            ControlledTaskExecutor.runOnFxAndWait(() -> {
                Parent mainRoot = stage.getScene().getRoot();
                require(mainRoot.lookup("#logoutButton") instanceof Button,
                        "Successful login opens the main application.");
                mainController.set(
                        (MainController) getController(mainRoot));
                oldMainRoot.set(mainRoot);
                require(passwordArrayWasCleared(userService),
                        "Successful authentication clears the temporary password array.");
                Button logout = (Button) mainRoot.lookup("#logoutButton");
                logout.fire();
            });
            require(dashboardRefreshAttempted.await(5, TimeUnit.SECONDS)
                            && dashboardRefreshCalls.get() == 1,
                    "Login Dashboard refresh stops at its test-only ProductService before DAO access.");
            require(stage.getScene().getRoot().lookup("#loginButton") instanceof Button,
                    role + " logout recreates the login screen.");
            require(readSession(mainController.get()) == null,
                    role + " logout clears the authenticated session.");
            ControlledTaskExecutor.runOnFxAndWait(() -> {
                Parent oldRoot = oldMainRoot.get();
                require(readContentAreaSize(mainController.get()) == 0,
                        "Logout removes old authenticated screen content.");
                require(((Button) oldRoot.lookup("#productsButton")).isDisabled()
                                && ((Button) oldRoot.lookup("#salesButton")).isDisabled(),
                        "Logout disables old authenticated navigation.");
            });

            ControlledTaskExecutor.runOnFxAndWait(() -> {
                try {
                    Method handleLogout =
                            MainController.class.getDeclaredMethod("handleLogout");
                    handleLogout.setAccessible(true);
                    handleLogout.invoke(mainController.get());
                    handleLogout.invoke(mainController.get());
                    Method handleProducts =
                            MainController.class.getDeclaredMethod("handleProductsNavigation");
                    handleProducts.setAccessible(true);
                    handleProducts.invoke(mainController.get());
                    Method handleSales =
                            MainController.class.getDeclaredMethod("handleSalesNavigation");
                    handleSales.setAccessible(true);
                    handleSales.invoke(mainController.get());
                } catch (ReflectiveOperationException exception) {
                    throw new AssertionError("Repeated logout should be safely callable.",
                            exception);
                }
            });
            require(stage.getScene().getRoot().lookup("#loginButton") instanceof Button,
                    "Repeated logout leaves the login scene unchanged.");
            ControlledTaskExecutor.runOnFxAndWait(stage::close);
        }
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
                LoginLogoutStartupTest.class.getResource("/com/inventory/view/login-view.fxml"));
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
        root.setUserData(loader.getController());
        root.getStylesheets().add(
                LoginLogoutStartupTest.class.getResource("/com/inventory/css/login.css")
                        .toExternalForm());
        return root;
    }

    private static Object getController(Parent root) {
        if (root.getUserData() instanceof MainController mainController) {
            return mainController;
        }
        throw new AssertionError("FXML controller should be available.");
    }

    private static AuthenticatedSession readSession(MainController controller) {
        try {
            Field field = MainController.class.getDeclaredField("authenticatedSession");
            field.setAccessible(true);
            return (AuthenticatedSession) field.get(controller);
        } catch (ReflectiveOperationException exception) {
            throw new AssertionError("Could not inspect authenticated session.", exception);
        }
    }

    private static int readContentAreaSize(MainController controller) {
        try {
            Field field = MainController.class.getDeclaredField("contentArea");
            field.setAccessible(true);
            javafx.scene.layout.VBox content =
                    (javafx.scene.layout.VBox) field.get(controller);
            return content.getChildren().size();
        } catch (ReflectiveOperationException exception) {
            throw new AssertionError("Could not inspect old authenticated content.", exception);
        }
    }

    private static void require(boolean condition, String message) {
        if (!condition) {
            throw new AssertionError(message);
        }
    }

    private static boolean passwordArrayWasCleared(CountingUserService userService) {
        char[] password = userService.lastAuthenticationPassword;
        if (password == null) {
            return false;
        }
        for (char character : password) {
            if (character != '\0') {
                return false;
            }
        }
        return true;
    }

    private static final class CountingUserService extends UserService {
        private final String role;
        private volatile boolean invalidPassword;
        private volatile boolean authenticationFailure;
        private volatile char[] lastAuthenticationPassword;

        private CountingUserService(String role) {
            super(new UserDao());
            this.role = role;
        }

        @Override
        public Optional<User> authenticate(String username, char[] password)
                throws SQLException, GeneralSecurityException {
            lastAuthenticationPassword = password;
            if (authenticationFailure) {
                throw new SQLException("Deterministic authentication task failure.");
            }
            if (invalidPassword) {
                return Optional.empty();
            }
            return Optional.of(new User(
                    role.equals("ADMIN") ? 1L : 2L,
                    username,
                    "unused",
                    role,
                    null));
        }
    }
}
