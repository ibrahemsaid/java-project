package com.inventory.controller;

import com.inventory.model.User;
import com.inventory.dao.SaleDao;
import com.inventory.dao.SaleItemDao;
import com.inventory.service.CategoryService;
import com.inventory.service.ProductService;
import com.inventory.service.SaleService;
import com.inventory.service.UserService;
import com.inventory.dao.ReportDao;
import com.inventory.service.ReportService;
import javafx.fxml.FXML;
import javafx.fxml.FXMLLoader;
import javafx.concurrent.Task;
import javafx.scene.Parent;
import javafx.scene.Scene;
import javafx.scene.control.Alert;
import javafx.scene.control.Button;
import javafx.scene.control.Label;
import javafx.scene.control.Hyperlink;
import javafx.scene.control.PasswordField;
import javafx.scene.control.TextField;
import javafx.stage.Stage;

import java.io.IOException;
import java.security.GeneralSecurityException;
import java.sql.SQLException;
import java.util.Arrays;
import java.util.Optional;
import java.util.Objects;
import java.util.concurrent.Executor;
import java.util.logging.Level;
import java.util.logging.Logger;

public class LoginController {
    private static final Logger LOGGER =
            Logger.getLogger(LoginController.class.getName());

    private final UserService userService;
    private final CategoryService categoryService;
    private final ProductService productService;
    private final SaleService saleService;
    private final SaleDao saleDao;
    private final SaleItemDao saleItemDao;
    private final ReportService reportService;
    private final Executor backgroundExecutor;

    @FXML
    private TextField usernameField;

    @FXML
    private PasswordField passwordField;

    @FXML
    private Button loginButton;

    @FXML
    private Label feedbackLabel;

    @FXML
    private Hyperlink registerLink;

    private boolean loginInProgress;

    public LoginController(
            UserService userService,
            CategoryService categoryService,
            ProductService productService,
            SaleService saleService,
            SaleDao saleDao,
            SaleItemDao saleItemDao) {
        this(userService, categoryService, productService, saleService, saleDao,
                saleItemDao, new ReportService(new ReportDao()));
    }

    public LoginController(
            UserService userService,
            CategoryService categoryService,
            ProductService productService,
            SaleService saleService,
            SaleDao saleDao,
            SaleItemDao saleItemDao,
            ReportService reportService) {
        this(
                userService,
                categoryService,
                productService,
                saleService,
                saleDao,
                saleItemDao,
                reportService,
                BackgroundTaskExecutor.daemonThreads("login-authentication"));
    }

    LoginController(
            UserService userService,
            CategoryService categoryService,
            ProductService productService,
            SaleService saleService,
            SaleDao saleDao,
            SaleItemDao saleItemDao,
            ReportService reportService,
            Executor backgroundExecutor) {
        this.userService = userService;
        this.categoryService = categoryService;
        this.productService = productService;
        this.saleService = saleService;
        this.saleDao = saleDao;
        this.saleItemDao = saleItemDao;
        this.reportService = Objects.requireNonNull(reportService);
        this.backgroundExecutor = Objects.requireNonNull(backgroundExecutor);
    }

    @FXML
    private void handleLogin() {
        if (loginInProgress) {
            return;
        }

        String username = usernameField.getText();
        String passwordText = passwordField.getText();
        feedbackLabel.getStyleClass().remove("feedback-success");
        if (username == null || username.isBlank()) {
            feedbackLabel.setText("Enter your username.");
            passwordField.clear();
            return;
        }
        if (passwordText == null || passwordText.isBlank()) {
            feedbackLabel.setText("Enter your password.");
            passwordField.clear();
            return;
        }

        String usernameSnapshot = username.trim();
        char[] password = passwordText.toCharArray();
        setLoginInProgress(true);
        passwordField.clear();
        feedbackLabel.setText("");

        Task<Optional<User>> task = new Task<>() {
            @Override
            protected Optional<User> call()
                    throws SQLException, GeneralSecurityException {
                try {
                    return userService.authenticate(usernameSnapshot, password);
                } finally {
                    Arrays.fill(password, '\0');
                }
            }
        };
        task.setOnSucceeded(event -> {
            try {
                Optional<User> authenticatedUser = task.getValue();
                if (authenticatedUser.isEmpty()) {
                    feedbackLabel.setText("Invalid username or password.");
                    return;
                }

                showMainView(authenticatedUser.get());
            } catch (IOException | RuntimeException exception) {
                LOGGER.log(Level.WARNING, "Unable to complete sign-in.", exception);
                feedbackLabel.setText("Unable to sign in right now. Please try again later.");
            } finally {
                finishLogin(password);
            }
        });
        task.setOnFailed(event -> {
            LOGGER.log(Level.WARNING, "Unable to authenticate user.", task.getException());
            feedbackLabel.setText("Unable to sign in right now. Please try again later.");
            finishLogin(password);
        });
        task.setOnCancelled(event -> {
            feedbackLabel.setText("Sign-in was cancelled. Please try again.");
            finishLogin(password);
        });
        try {
            backgroundExecutor.execute(task);
        } catch (RuntimeException exception) {
            LOGGER.log(Level.WARNING, "Unable to start sign-in task.", exception);
            feedbackLabel.setText("Unable to sign in right now. Please try again later.");
            finishLogin(password);
        }
    }

    @FXML
    private void handleRegisterNavigation() {
        if (loginInProgress) {
            return;
        }
        passwordField.clear();
        feedbackLabel.setText("");
        feedbackLabel.getStyleClass().remove("feedback-success");
        try {
            FXMLLoader loader = new FXMLLoader(
                    getClass().getResource("/com/inventory/view/register-view.fxml"));
            loader.setControllerFactory(controllerType -> {
                if (controllerType == RegisterController.class) {
                    return new RegisterController(
                            userService,
                            categoryService,
                            productService,
                            saleService,
                            saleDao,
                            saleItemDao,
                            reportService,
                            backgroundExecutor);
                }
                throw new IllegalStateException(
                        "No controller factory is configured for " + controllerType.getName());
            });
            Parent root = loader.load();
            Stage stage = (Stage) registerLink.getScene().getWindow();
            Scene scene = new Scene(root, 480, 620);
            scene.getStylesheets().add(
                    getClass().getResource("/com/inventory/css/login.css").toExternalForm());
            stage.setMinWidth(420);
            stage.setMinHeight(560);
            stage.setWidth(480);
            stage.setHeight(620);
            stage.setScene(scene);
        } catch (IOException exception) {
            feedbackLabel.setText("Unable to open registration right now. Please try again.");
        }
    }

    void showRegistrationSuccess(String username, String message) {
        usernameField.setText(username);
        passwordField.clear();
        feedbackLabel.setText(message);
        if (!feedbackLabel.getStyleClass().contains("feedback-success")) {
            feedbackLabel.getStyleClass().add("feedback-success");
        }
    }

    private void showMainView(User user) throws IOException {
        FXMLLoader loader = new FXMLLoader(
                getClass().getResource("/com/inventory/view/main-view.fxml"));
        loader.setControllerFactory(controllerType -> {
            if (controllerType == MainController.class) {
                return new MainController(
                        categoryService,
                        productService,
                        saleService,
                        saleDao,
                        saleItemDao,
                        userService,
                        reportService);
            }
            throw new IllegalStateException(
                    "No controller factory is configured for " + controllerType.getName());
        });
        Parent root = loader.load();

        Stage stage = (Stage) loginButton.getScene().getWindow();
        MainController mainController = loader.getController();
        mainController.initializeAuthenticatedSession(
                new AuthenticatedSession(user.getId(), user.getUsername(), user.getRole()));
        mainController.setLogoutAction(() -> returnToLogin(stage));

        Scene scene = new Scene(root, 1100, 720);
        scene.getStylesheets().add(
                getClass().getResource("/com/inventory/css/main.css").toExternalForm());

        stage.setMinWidth(900);
        stage.setMinHeight(600);
        stage.setWidth(1100);
        stage.setHeight(720);
        stage.setScene(scene);
    }

    private void setLoginInProgress(boolean inProgress) {
        loginInProgress = inProgress;
        loginButton.setDisable(inProgress);
        usernameField.setDisable(inProgress);
        passwordField.setDisable(inProgress);
        registerLink.setDisable(inProgress);
    }

    private void finishLogin(char[] password) {
        Arrays.fill(password, '\0');
        passwordField.clear();
        setLoginInProgress(false);
    }

    private boolean returnToLogin(Stage stage) {
        try {
            FXMLLoader loader = new FXMLLoader(
                    getClass().getResource("/com/inventory/view/login-view.fxml"));
            loader.setControllerFactory(controllerType -> {
                if (controllerType == LoginController.class) {
                    return new LoginController(
                            userService,
                            categoryService,
                            productService,
                            saleService,
                            saleDao,
                            saleItemDao,
                            reportService,
                            backgroundExecutor);
                }
                throw new IllegalStateException(
                        "No controller factory is configured for " + controllerType.getName());
            });
            Parent root = loader.load();

            Scene scene = new Scene(root, 480, 560);
            scene.getStylesheets().add(
                    getClass().getResource("/com/inventory/css/login.css").toExternalForm());

            stage.setMinWidth(420);
            stage.setMinHeight(500);
            stage.setWidth(480);
            stage.setHeight(560);
            stage.setScene(scene);
            return true;
        } catch (IOException exception) {
            Alert alert = new Alert(Alert.AlertType.ERROR);
            alert.setTitle("Logout failed");
            alert.setHeaderText("Unable to return to the sign-in screen.");
            alert.setContentText("No account data was changed. Please try logging out again.");
            alert.showAndWait();
            return false;
        }
    }

}
