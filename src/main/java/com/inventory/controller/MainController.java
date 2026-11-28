package com.inventory.controller;

import com.inventory.service.CategoryService;
import com.inventory.dao.UserDao;
import com.inventory.dao.ProductDao;
import com.inventory.dao.SaleDao;
import com.inventory.dao.SaleItemDao;
import com.inventory.dao.StockMovementDao;
import com.inventory.service.ProductService;
import com.inventory.service.ReportService;
import com.inventory.service.SaleService;
import com.inventory.service.StockMovementService;
import com.inventory.service.DashboardService;
import com.inventory.service.UserService;
import com.inventory.dao.ReportDao;
import javafx.fxml.FXMLLoader;
import javafx.fxml.FXML;
import javafx.scene.Node;
import javafx.scene.Parent;
import javafx.scene.control.Alert;
import javafx.scene.control.Button;
import javafx.scene.control.Label;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.VBox;

import java.io.IOException;
import java.util.List;
import java.util.Objects;
import java.util.function.BooleanSupplier;
import java.util.logging.Level;
import java.util.logging.Logger;

public class MainController {
    private static final Logger LOGGER = Logger.getLogger(MainController.class.getName());

    private final CategoryService categoryService;
    private final ProductService productService;
    private final SaleService saleService;
    private final SaleDao saleDao;
    private final SaleItemDao saleItemDao;
    private final UserService userService;
    private final ReportService reportService;
    private final StockMovementService stockMovementService;
    private final DashboardService dashboardService;

    @FXML
    private VBox contentArea;

    @FXML
    private Label usernameLabel;

    @FXML
    private Label roleLabel;

    @FXML
    private Button dashboardButton;

    @FXML
    private Button productsButton;

    @FXML
    private Button categoriesButton;

    @FXML
    private Button salesButton;

    @FXML
    private Button stockMovementsButton;

    @FXML
    private Button usersButton;

    @FXML
    private Button reportsButton;

    @FXML
    private Button logoutButton;

    private List<Button> navigationButtons;
    private AuthenticatedSession authenticatedSession;
    private DashboardController currentDashboardController;
    private DisposableController currentContentController;
    private BooleanSupplier logoutAction;
    private boolean salesCheckoutInProgress;

    public MainController(
            CategoryService categoryService,
            ProductService productService,
            SaleService saleService,
            SaleDao saleDao,
            SaleItemDao saleItemDao) {
        this(categoryService, productService, saleService, saleDao, saleItemDao,
                new UserService(new UserDao()),
                new ReportService(new ReportDao()),
                new StockMovementService(new ProductDao(), new com.inventory.dao.StockMovementDao()));
    }

    public MainController(
            CategoryService categoryService,
            ProductService productService,
            SaleService saleService,
            SaleDao saleDao,
            SaleItemDao saleItemDao,
            UserService userService,
            ReportService reportService) {
        this(categoryService, productService, saleService, saleDao, saleItemDao,
                userService, reportService,
                new StockMovementService(new ProductDao(), new com.inventory.dao.StockMovementDao()));
    }

    public MainController(
            CategoryService categoryService,
            ProductService productService,
            SaleService saleService,
            SaleDao saleDao,
            SaleItemDao saleItemDao,
            UserService userService,
            ReportService reportService,
            StockMovementService stockMovementService) {
        this(categoryService, productService, saleService, saleDao, saleItemDao,
                userService, reportService, stockMovementService,
                new DashboardService(
                        productService,
                        categoryService,
                        saleService,
                        reportService,
                        stockMovementService));
    }

    public MainController(
            CategoryService categoryService,
            ProductService productService,
            SaleService saleService,
            SaleDao saleDao,
            SaleItemDao saleItemDao,
            UserService userService,
            ReportService reportService,
            StockMovementService stockMovementService,
            DashboardService dashboardService) {
        this.categoryService = Objects.requireNonNull(categoryService);
        this.productService = Objects.requireNonNull(productService);
        this.saleService = Objects.requireNonNull(saleService);
        this.saleDao = Objects.requireNonNull(saleDao);
        this.saleItemDao = Objects.requireNonNull(saleItemDao);
        this.userService = Objects.requireNonNull(userService);
        this.reportService = Objects.requireNonNull(reportService);
        this.stockMovementService = Objects.requireNonNull(stockMovementService);
        this.dashboardService = Objects.requireNonNull(dashboardService);
    }

    @FXML
    private void initialize() {
        navigationButtons = List.of(
                dashboardButton, productsButton, categoriesButton, salesButton,
                stockMovementsButton, usersButton, reportsButton);
        categoriesButton.setVisible(false);
        categoriesButton.setManaged(false);
        stockMovementsButton.setVisible(false);
        stockMovementsButton.setManaged(false);
        usersButton.setVisible(false);
        usersButton.setManaged(false);
        reportsButton.setVisible(false);
        reportsButton.setManaged(false);
        selectNavigationButton(dashboardButton);
    }

    public void initializeAuthenticatedUser(long userId, String username, String role) {
        throw new UnsupportedOperationException(
                "Use initializeAuthenticatedSession with a session created by successful login.");
    }

    public void initializeAuthenticatedSession(AuthenticatedSession session) {
        Objects.requireNonNull(session, "Authenticated session must not be null.");
        if (!supportsCategories(session)) {
            throw new SecurityException("The authenticated role cannot access Categories.");
        }
        authenticatedSession = session;
        usernameLabel.setText(session.getUsername());
        roleLabel.setText(session.getRole());
        categoriesButton.setVisible(supportsCategories(session));
        categoriesButton.setManaged(supportsCategories(session));
        boolean admin = session.isAdmin();
        stockMovementsButton.setVisible(admin);
        stockMovementsButton.setManaged(admin);
        usersButton.setVisible(admin);
        usersButton.setManaged(admin);
        reportsButton.setVisible(admin);
        reportsButton.setManaged(admin);
        navigationButtons.forEach(button -> button.setDisable(false));
        logoutButton.setDisable(false);
        showDashboard();
        selectNavigationButton(dashboardButton);
    }

    public void setLogoutAction(BooleanSupplier logoutAction) {
        this.logoutAction = logoutAction;
    }

    @FXML
    private void handleDashboardNavigation() {
        if (salesCheckoutInProgress) {
            return;
        }
        showDashboard();
        selectNavigationButton(dashboardButton);
    }

    @FXML
    private void handleProductsNavigation() {
        if (salesCheckoutInProgress) {
            return;
        }
        if (authenticatedSession == null) {
            return;
        }
        try {
            FXMLLoader loader = new FXMLLoader(
                    getClass().getResource("/com/inventory/view/products-view.fxml"));
            loader.setControllerFactory(controllerType -> {
                if (controllerType == ProductController.class) {
                    return new ProductController(
                            productService,
                            categoryService,
                            authenticatedSession);
                }
                throw new IllegalStateException(
                        "No controller factory is configured for "
                                + controllerType.getName());
            });
            Parent productsView = loader.load();
            replaceContent(productsView);
            currentContentController = loader.getController();
            selectNavigationButton(productsButton);
        } catch (IOException | RuntimeException exception) {
            LOGGER.log(Level.SEVERE, "Unable to open the Products screen.", exception);
            Alert alert = new Alert(Alert.AlertType.ERROR);
            alert.setTitle("Products unavailable");
            alert.setHeaderText("Unable to open Products.");
            alert.setContentText("Please try again later.");
            alert.showAndWait();
        }
    }

    @FXML
    private void handleCategoriesNavigation() {
        if (salesCheckoutInProgress) {
            return;
        }
        if (!supportsCategories(authenticatedSession)) {
            showAccessDenied();
            return;
        }

        try {
            FXMLLoader loader = new FXMLLoader(
                    getClass().getResource("/com/inventory/view/categories-view.fxml"));
            loader.setControllerFactory(controllerType -> {
                if (controllerType == CategoryController.class) {
                    return new CategoryController(categoryService, authenticatedSession);
                }
                throw new IllegalStateException(
                        "No controller factory is configured for "
                                + controllerType.getName());
            });
            Parent categoriesView = loader.load();
            replaceContent(categoriesView);
            currentContentController = loader.getController();
            selectNavigationButton(categoriesButton);
        } catch (IOException | RuntimeException exception) {
            LOGGER.log(Level.SEVERE, "Unable to open the Categories screen.", exception);
            showNavigationError();
        }
    }

    @FXML
    private void handleSalesNavigation() {
        if (salesCheckoutInProgress) {
            return;
        }
        if (authenticatedSession == null) {
            return;
        }
        try {
            FXMLLoader loader = new FXMLLoader(
                    getClass().getResource("/com/inventory/view/sales-view.fxml"));
            loader.setControllerFactory(controllerType -> {
                if (controllerType == SalesController.class) {
                    return new SalesController(
                            productService,
                            saleService,
                            authenticatedSession,
                            this::setSalesCheckoutInProgress);
                }
                throw new IllegalStateException(
                        "No controller factory is configured for "
                                + controllerType.getName());
            });
            Parent salesView = loader.load();
            replaceContent(salesView);
            currentContentController = loader.getController();
            selectNavigationButton(salesButton);
        } catch (IOException | RuntimeException exception) {
            LOGGER.log(Level.SEVERE, "Unable to open the Sales & Invoices screen.", exception);
            Alert alert = new Alert(Alert.AlertType.ERROR);
            alert.setTitle("Sales & Invoices unavailable");
            alert.setHeaderText("Unable to open Sales & Invoices.");
            alert.setContentText("Please try again later.");
            alert.showAndWait();
        }
    }

    @FXML
    private void handleStockMovementsNavigation() {
        if (salesCheckoutInProgress) {
            return;
        }
        if (!isAdmin()) {
            showAccessDeniedFor("Stock Movements");
            return;
        }
        try {
            FXMLLoader loader = new FXMLLoader(
                    getClass().getResource("/com/inventory/view/stock-movement-view.fxml"));
            loader.setControllerFactory(controllerType -> {
                if (controllerType == StockMovementController.class) {
                    return new StockMovementController(
                            stockMovementService,
                            productService,
                            authenticatedSession);
                }
                throw new IllegalStateException(
                        "No controller factory is configured for "
                                + controllerType.getName());
            });
            Parent view = loader.load();
            replaceContent(view);
            currentContentController = loader.getController();
            selectNavigationButton(stockMovementsButton);
        } catch (IOException | RuntimeException exception) {
            LOGGER.log(Level.SEVERE, "Unable to open the Stock Movements screen.", exception);
            showModuleError("Stock Movements");
        }
    }

    @FXML
    private void handleUsersNavigation() {
        if (salesCheckoutInProgress) {
            return;
        }
        if (!isAdmin()) {
            showAccessDeniedFor("Users");
            return;
        }
        try {
            FXMLLoader loader = new FXMLLoader(
                    getClass().getResource("/com/inventory/view/users-view.fxml"));
            loader.setControllerFactory(controllerType -> {
                if (controllerType == UserController.class) {
                    return new UserController(userService, authenticatedSession);
                }
                throw new IllegalStateException(
                        "No controller factory is configured for "
                                + controllerType.getName());
            });
            Parent usersView = loader.load();
            replaceContent(usersView);
            currentContentController = loader.getController();
            selectNavigationButton(usersButton);
        } catch (IOException | RuntimeException exception) {
            LOGGER.log(Level.SEVERE, "Unable to open the Users screen.", exception);
            showModuleError("Users");
        }
    }

    @FXML
    private void handleReportsNavigation() {
        if (salesCheckoutInProgress) {
            return;
        }
        if (!isAdmin()) {
            showAccessDeniedFor("Reports");
            return;
        }
        try {
            FXMLLoader loader = new FXMLLoader(
                    getClass().getResource("/com/inventory/view/reports-view.fxml"));
            loader.setControllerFactory(controllerType -> {
                if (controllerType == ReportController.class) {
                    return new ReportController(reportService, authenticatedSession);
                }
                throw new IllegalStateException(
                        "No controller factory is configured for "
                                + controllerType.getName());
            });
            Parent reportsView = loader.load();
            replaceContent(reportsView);
            currentContentController = loader.getController();
            selectNavigationButton(reportsButton);
        } catch (IOException | RuntimeException exception) {
            LOGGER.log(Level.SEVERE, "Unable to open the Reports screen.", exception);
            showModuleError("Reports");
        }
    }

    @FXML
    private void handleLogout() {
        if (salesCheckoutInProgress) {
            return;
        }
        if (authenticatedSession == null) {
            return;
        }
        if (logoutAction == null) {
            throw new IllegalStateException("Logout action has not been configured.");
        }
        if (logoutAction.getAsBoolean()) {
            clearAuthenticatedUser();
        }
    }

    private void showDashboard() {
        if (authenticatedSession == null) {
            return;
        }
        try {
            FXMLLoader loader = new FXMLLoader(
                    getClass().getResource("/com/inventory/view/dashboard-view.fxml"));
            loader.setControllerFactory(controllerType -> {
                if (controllerType == DashboardController.class) {
                    return new DashboardController(
                            dashboardService,
                            authenticatedSession);
                }
                throw new IllegalStateException(
                        "No controller factory is configured for "
                                + controllerType.getName());
            });
            Parent dashboardView = loader.load();
            replaceContent(dashboardView);
            currentDashboardController = loader.getController();
            currentContentController = currentDashboardController;
        } catch (IOException | RuntimeException exception) {
            LOGGER.log(Level.SEVERE, "Unable to open the Dashboard.", exception);
            showModuleError("Dashboard");
        }
    }

    private void showComingSoon(String sectionName) {
        Label title = new Label(sectionName);
        title.getStyleClass().add("page-title");

        Label comingSoon = new Label("This module is coming soon.");
        comingSoon.getStyleClass().add("coming-soon-title");

        Label description = new Label(
                "This section is a placeholder. No module data is displayed here yet.");
        description.getStyleClass().add("coming-soon-description");
        description.setWrapText(true);

        VBox placeholder = new VBox(12, comingSoon, description);
        placeholder.getStyleClass().add("coming-soon-card");
        replaceContent(title, placeholder);
    }

    private void showAccessDenied() {
        Label title = new Label("Categories");
        title.getStyleClass().add("page-title");

        Label message = new Label("Sign in to view categories.");
        message.setId("accessDeniedMessage");
        message.getStyleClass().add("coming-soon-description");

        VBox accessDenied = new VBox(12, message);
        accessDenied.getStyleClass().add("coming-soon-card");
        replaceContent(title, accessDenied);
    }

    private boolean supportsCategories(AuthenticatedSession session) {
        return session != null
                && ("ADMIN".equals(session.getRole()) || "USER".equals(session.getRole()));
    }

    private void showNavigationError() {
        Alert alert = new Alert(Alert.AlertType.ERROR);
        alert.setTitle("Categories unavailable");
        alert.setHeaderText("Unable to open Categories.");
        alert.setContentText("Please try again later.");
        alert.showAndWait();
    }

    private void showAccessDeniedFor(String moduleName) {
        Label title = new Label(moduleName);
        title.getStyleClass().add("page-title");
        Label message = new Label("Only Admin users can access " + moduleName + ".");
        message.getStyleClass().add("coming-soon-description");
        VBox accessDenied = new VBox(12, message);
        accessDenied.getStyleClass().add("coming-soon-card");
        replaceContent(title, accessDenied);
    }

    private void showModuleError(String moduleName) {
        Alert alert = new Alert(Alert.AlertType.ERROR);
        alert.setTitle(moduleName + " unavailable");
        alert.setHeaderText("Unable to open " + moduleName + ".");
        alert.setContentText("Please try again later.");
        alert.showAndWait();
    }

    private boolean isAdmin() {
        return authenticatedSession != null && authenticatedSession.isAdmin();
    }

    private void selectNavigationButton(Button selectedButton) {
        for (Button button : navigationButtons) {
            button.getStyleClass().remove("selected");
        }
        selectedButton.getStyleClass().add("selected");
    }

    private void replaceContent(Node... views) {
        if (currentContentController != null) {
            currentContentController.dispose();
            currentContentController = null;
        }
        if (currentDashboardController != null) {
            currentDashboardController = null;
        }
        contentArea.getChildren().setAll(views);
    }

    private void clearAuthenticatedUser() {
        authenticatedSession = null;
        usernameLabel.setText("");
        roleLabel.setText("");
        replaceContent();
        categoriesButton.setVisible(false);
        categoriesButton.setManaged(false);
        stockMovementsButton.setVisible(false);
        stockMovementsButton.setManaged(false);
        usersButton.setVisible(false);
        usersButton.setManaged(false);
        reportsButton.setVisible(false);
        reportsButton.setManaged(false);
        navigationButtons.forEach(button -> button.setDisable(true));
        logoutButton.setDisable(true);
    }

    private void setSalesCheckoutInProgress(boolean inProgress) {
        salesCheckoutInProgress = inProgress;
        navigationButtons.forEach(button -> button.setDisable(inProgress));
        logoutButton.setDisable(inProgress);
    }
}
