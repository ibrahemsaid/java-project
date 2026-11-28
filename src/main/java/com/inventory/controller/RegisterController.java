package com.inventory.controller;

import com.inventory.dao.SaleDao;
import com.inventory.dao.SaleItemDao;
import com.inventory.dao.ReportDao;
import com.inventory.service.CategoryService;
import com.inventory.service.ProductService;
import com.inventory.service.ReportService;
import com.inventory.service.SaleService;
import com.inventory.service.UserService;
import javafx.concurrent.Task;
import javafx.fxml.FXML;
import javafx.fxml.FXMLLoader;
import javafx.scene.Parent;
import javafx.scene.Scene;
import javafx.scene.control.Button;
import javafx.scene.control.Label;
import javafx.scene.control.PasswordField;
import javafx.scene.control.TextField;
import javafx.stage.Stage;

import java.io.IOException;
import java.security.GeneralSecurityException;
import java.sql.SQLException;
import java.util.Arrays;
import java.util.Objects;
import java.util.concurrent.Executor;
import java.util.logging.Level;
import java.util.logging.Logger;

public class RegisterController {
    private static final Logger LOGGER =
            Logger.getLogger(RegisterController.class.getName());

    private static final String REGISTRATION_SUCCESS_MESSAGE =
            "Account created. Sign in with your new credentials.";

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
    private PasswordField confirmPasswordField;

    @FXML
    private Button registerButton;

    @FXML
    private Button backToLoginButton;

    @FXML
    private Label feedbackLabel;

    private boolean registrationInProgress;

    public RegisterController(
            UserService userService,
            CategoryService categoryService,
            ProductService productService,
            SaleService saleService,
            SaleDao saleDao,
            SaleItemDao saleItemDao) {
        this(
                userService,
                categoryService,
                productService,
                saleService,
                saleDao,
                saleItemDao,
                new ReportService(new ReportDao()),
                BackgroundTaskExecutor.daemonThreads("user-registration"));
    }

    RegisterController(
            UserService userService,
            CategoryService categoryService,
            ProductService productService,
            SaleService saleService,
            SaleDao saleDao,
            SaleItemDao saleItemDao,
            Executor backgroundExecutor) {
        this(
                userService,
                categoryService,
                productService,
                saleService,
                saleDao,
                saleItemDao,
                new ReportService(new ReportDao()),
                backgroundExecutor);
    }

    RegisterController(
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
    private void handleRegister() {
        if (registrationInProgress) {
            return;
        }

        char[] password = passwordField.getText().toCharArray();
        char[] confirmation = confirmPasswordField.getText().toCharArray();
        registrationInProgress = true;
        setRegistrationInProgress(true);
        passwordField.clear();
        confirmPasswordField.clear();
        feedbackLabel.setText("");
        String username = usernameField.getText();
        Task<com.inventory.model.User> task = new Task<>() {
            @Override
            protected com.inventory.model.User call()
                    throws SQLException, GeneralSecurityException {
                try {
                    return userService.registerUser(username, password, confirmation);
                } finally {
                    Arrays.fill(password, '\0');
                    Arrays.fill(confirmation, '\0');
                }
            }
        };
        task.setOnSucceeded(event -> {
            try {
                com.inventory.model.User registeredUser = task.getValue();
                try {
                    showLoginView(
                            registeredUser.getUsername(), REGISTRATION_SUCCESS_MESSAGE);
                } catch (IOException | RuntimeException exception) {
                    LOGGER.log(Level.WARNING,
                            "Account was created, but Login could not be opened.",
                            exception);
                    feedbackLabel.setText(
                            "Account created, but Login could not be opened. Use Back to Login.");
                }
            } finally {
                finishRegistration(password, confirmation);
            }
        });
        task.setOnFailed(event -> {
            Throwable failure = task.getException();
            if (failure instanceof IllegalArgumentException validationFailure) {
                feedbackLabel.setText(validationFailure.getMessage());
            } else {
                LOGGER.log(Level.WARNING, "Unable to register user.", failure);
                feedbackLabel.setText(
                        "Unable to create your account right now. Please try again later.");
            }
            finishRegistration(password, confirmation);
        });
        task.setOnCancelled(event -> {
            feedbackLabel.setText("Registration was cancelled. Please try again.");
            finishRegistration(password, confirmation);
        });
        try {
            backgroundExecutor.execute(task);
        } catch (RuntimeException exception) {
            LOGGER.log(Level.WARNING, "Unable to start registration task.", exception);
            feedbackLabel.setText(
                    "Unable to create your account right now. Please try again later.");
            finishRegistration(password, confirmation);
        }
    }

    @FXML
    private void handleBackToLogin() {
        if (registrationInProgress) {
            return;
        }
        passwordField.clear();
        confirmPasswordField.clear();
        feedbackLabel.setText("");
        try {
            showLoginView(null, null);
        } catch (IOException exception) {
            feedbackLabel.setText("Unable to return to Login right now. Please try again.");
        }
    }

    private void setRegistrationInProgress(boolean inProgress) {
        registrationInProgress = inProgress;
        registerButton.setDisable(inProgress);
        backToLoginButton.setDisable(inProgress);
        usernameField.setDisable(inProgress);
        passwordField.setDisable(inProgress);
        confirmPasswordField.setDisable(inProgress);
    }

    private void finishRegistration(char[] password, char[] confirmation) {
        Arrays.fill(password, '\0');
        Arrays.fill(confirmation, '\0');
        passwordField.clear();
        confirmPasswordField.clear();
        setRegistrationInProgress(false);
    }

    private void showLoginView(String registeredUsername, String successMessage)
            throws IOException {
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
        LoginController loginController = loader.getController();
        if (successMessage != null) {
            loginController.showRegistrationSuccess(registeredUsername, successMessage);
        }

        Stage stage = (Stage) backToLoginButton.getScene().getWindow();
        Scene scene = new Scene(root, 480, 560);
        scene.getStylesheets().add(
                getClass().getResource("/com/inventory/css/login.css").toExternalForm());
        stage.setMinWidth(420);
        stage.setMinHeight(500);
        stage.setWidth(480);
        stage.setHeight(560);
        stage.setScene(scene);
    }
}
