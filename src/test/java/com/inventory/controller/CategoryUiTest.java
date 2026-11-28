package com.inventory.controller;

import com.inventory.TestDashboardService;
import com.inventory.dao.CategoryDao;
import com.inventory.dao.CategoryPageResult;
import com.inventory.dao.ProductDao;
import com.inventory.dao.ReportDao;
import com.inventory.dao.SaleDao;
import com.inventory.dao.SaleItemDao;
import com.inventory.dao.StockMovementDao;
import com.inventory.dao.UserDao;
import com.inventory.model.Category;
import com.inventory.service.CategoryService;
import com.inventory.service.ProductService;
import com.inventory.service.ReportService;
import com.inventory.service.SaleService;
import com.inventory.service.StockMovementService;
import com.inventory.service.UserService;
import com.inventory.util.PaginationComponent;
import javafx.application.Platform;
import javafx.fxml.FXMLLoader;
import javafx.scene.Parent;
import javafx.scene.control.Button;
import javafx.scene.control.TextField;
import javafx.scene.control.TableView;
import javafx.scene.layout.VBox;

import java.io.IOException;
import java.lang.reflect.Field;
import java.sql.SQLException;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;

public final class CategoryUiTest {
    @Test
    void verifiesCategoryNavigationSearchAndRoleControls() throws Exception {
        CountDownLatch completed = new CountDownLatch(1);
        AtomicReference<Throwable> failure = new AtomicReference<>();
        InMemoryCategoryService categoryService = createInMemoryService();
        TestDashboardService dashboardService = new TestDashboardService(2);

        Platform.startup(() -> {
            try {
                Parent adminRoot = loadMainView(categoryService, dashboardService);
                MainController adminController = getController(adminRoot);
                adminController.initializeAuthenticatedSession(
                        new AuthenticatedSession(1, "admin", "ADMIN"));

                Button adminCategoriesButton =
                        (Button) adminRoot.lookup("#categoriesButton");
                require(
                        adminCategoriesButton.isVisible() && adminCategoriesButton.isManaged(),
                        "Admin can see the Categories navigation button.");
                adminCategoriesButton.fire();

                VBox adminContent = getContentArea(adminController);
                Parent categoriesView = (Parent) adminContent.getChildren().get(0);
                require(
                        categoriesView.lookup("#categoryTable") instanceof TableView<?>,
                        "Categories FXML loads and provides its TableView.");
                require(
                        categoriesView.lookup("#categorySearchField") instanceof TextField
                                && categoriesView.lookup("#categoryPagination")
                                        instanceof PaginationComponent,
                        "Categories FXML provides search and pagination.");
                require(
                        categoriesView.lookup("#addButton") instanceof Button
                                && categoriesView.lookup("#editButton") instanceof Button
                                && categoriesView.lookup("#deleteButton") instanceof Button
                                && categoriesView.lookup("#refreshButton") instanceof Button,
                        "Categories FXML provides all required action buttons.");

                Parent regularRoot = loadMainView(categoryService, dashboardService);
                MainController regularController = getController(regularRoot);
                regularController.initializeAuthenticatedSession(
                        new AuthenticatedSession(2, "regular", "USER"));
                Button regularCategoriesButton =
                        (Button) regularRoot.lookup("#categoriesButton");
                require(
                        regularCategoriesButton.isVisible()
                                && regularCategoriesButton.isManaged(),
                        "Regular users can open Categories.");
                regularCategoriesButton.fire();

                VBox regularContent = getContentArea(regularController);
                Parent regularCategoriesView = (Parent) regularContent.getChildren().get(0);
                require(
                        regularCategoriesView.lookup("#categorySearchField") instanceof TextField
                                && regularCategoriesView.lookup("#categoryTable")
                                        instanceof TableView<?>,
                        "Regular users can view and search categories.");
                require(
                        !regularCategoriesView.lookup("#addButton").isVisible()
                                && !regularCategoriesView.lookup("#editButton").isVisible()
                                && !regularCategoriesView.lookup("#deleteButton").isVisible(),
                        "Regular users cannot see category mutation controls.");

                TextField searchField =
                        (TextField) regularCategoriesView.lookup("#categorySearchField");
                PaginationComponent pagination =
                        (PaginationComponent) regularCategoriesView.lookup("#categoryPagination");
                pagination.setTotalItems(60);
                pagination.getChildren().stream()
                        .filter(node -> node instanceof Button button
                                && "Last".equals(button.getText()))
                        .map(Button.class::cast)
                        .findFirst()
                        .orElseThrow()
                        .fire();
                require(pagination.getCurrentPage() == 3,
                        "The category table can navigate to the last page.");
                searchField.setText("Office");
                require(pagination.getCurrentPage() == 1,
                        "Changing category search resets pagination to page 1.");
                System.out.println("Category UI checks passed.");
            } catch (Throwable exception) {
                failure.set(exception);
            } finally {
                completed.countDown();
            }
        });

        if (!completed.await(15, TimeUnit.SECONDS)) {
            Platform.exit();
            throw new AssertionError("JavaFX UI checks timed out.");
        }
        require(dashboardService.awaitRequests(5, TimeUnit.SECONDS)
                        && dashboardService.requestCount() == 2,
                "Both authenticated MainControllers use the test DashboardService.");
        require(categoryService.officeSearch.await(5, TimeUnit.SECONDS),
                "Debounced category search should eventually reach the service.");
        SearchRequest searchRequest = categoryService.officeRequest.get();
        require(searchRequest != null
                        && searchRequest.page() == 1
                        && "Office".equals(searchRequest.query()),
                "The debounced category search should request the first page.");
        Platform.exit();

        Throwable testFailure = failure.get();
        if (testFailure != null) {
            throw new AssertionError("Category UI checks failed.", testFailure);
        }
    }

    private static Parent loadMainView(
            CategoryService categoryService,
            TestDashboardService dashboardService) throws IOException {
        FXMLLoader loader = new FXMLLoader(
                CategoryUiTest.class.getResource("/com/inventory/view/main-view.fxml"));
        loader.setControllerFactory(controllerType -> {
            if (controllerType == MainController.class) {
                ProductDao productDao = new ProductDao();
                SaleDao saleDao = new SaleDao();
                SaleItemDao saleItemDao = new SaleItemDao();
                StockMovementDao stockMovementDao = new StockMovementDao();
                return new MainController(
                        categoryService,
                        new ProductService(
                                productDao, new CategoryDao(), stockMovementDao),
                        new SaleService(
                                productDao, saleDao, saleItemDao, stockMovementDao),
                        saleDao,
                        saleItemDao,
                        new UserService(new UserDao()),
                        new ReportService(new ReportDao()),
                        new StockMovementService(productDao, stockMovementDao),
                        dashboardService);
            }
            throw new IllegalStateException(
                    "No controller factory is configured for " + controllerType.getName());
        });
        Parent root = loader.load();
        root.setUserData(loader.getController());
        return root;
    }

    private static MainController getController(Parent root) {
        if (!(root.getUserData() instanceof MainController)) {
            throw new AssertionError("Main controller was not initialized.");
        }
        return (MainController) root.getUserData();
    }

    private static VBox getContentArea(MainController controller) throws ReflectiveOperationException {
        Field field = MainController.class.getDeclaredField("contentArea");
        field.setAccessible(true);
        return (VBox) field.get(controller);
    }

    private static InMemoryCategoryService createInMemoryService() {
        return new InMemoryCategoryService();
    }

    private static final class InMemoryCategoryService extends CategoryService {
        private final CountDownLatch officeSearch = new CountDownLatch(1);
        private final AtomicReference<SearchRequest> officeRequest = new AtomicReference<>();

        private InMemoryCategoryService() {
            super(new CategoryDao());
        }

        @Override
        public CategoryPageResult getCategoriesPage(String query, int page, int pageSize) {
            if ("Office".equals(query)) {
                officeRequest.set(new SearchRequest(query, page, pageSize));
                officeSearch.countDown();
            }
            return new CategoryPageResult(List.of(new Category(1, "Office")), 60);
        }

        @Override
        public CategoryPageResult getCategoriesPage(
                String query,
                int page,
                int pageSize,
                CategoryDao.SortField sortField,
                CategoryDao.SortDirection sortDirection) {
            return getCategoriesPage(query, page, pageSize);
        }

        @Override
        public List<Category> getAllCategories() {
            return List.of(new Category(1, "Office"));
        }

        @Override
        public Category createCategory(
                AuthenticatedSession session, Category category)
                throws SQLException {
            category.setId(2);
            return category;
        }

        @Override
        public CategoryService.UpdateResult updateCategory(
                AuthenticatedSession session, Category category)
                throws SQLException {
            return CategoryService.UpdateResult.UPDATED;
        }

        @Override
        public boolean deleteCategory(AuthenticatedSession session, long id)
                throws SQLException {
            return true;
        }
    }

    private record SearchRequest(String query, int page, int pageSize) {
    }

    private static void require(boolean condition, String checkName) {
        if (!condition) {
            throw new AssertionError(checkName);
        }
    }
}
