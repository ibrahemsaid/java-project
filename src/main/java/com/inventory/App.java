package com.inventory;

import com.inventory.controller.BackgroundTaskExecutor;
import com.inventory.controller.LoginController;
import com.inventory.dao.CategoryDao;
import com.inventory.dao.ProductDao;
import com.inventory.dao.SaleDao;
import com.inventory.dao.SaleItemDao;
import com.inventory.dao.StockMovementDao;
import com.inventory.dao.UserDao;
import com.inventory.service.CategoryService;
import com.inventory.service.ProductService;
import com.inventory.service.SaleService;
import com.inventory.service.UserService;
import javafx.application.Application;
import javafx.fxml.FXMLLoader;
import javafx.scene.Parent;
import javafx.scene.Scene;
import javafx.stage.Stage;

import java.io.IOException;
import java.net.URL;
import java.util.Objects;

public class App extends Application {
    @Override
    public void start(Stage stage) throws IOException {
        Objects.requireNonNull(stage, "JavaFX stage must not be null.");
        CategoryDao categoryDao = new CategoryDao();
        ProductDao productDao = new ProductDao();
        SaleDao saleDao = new SaleDao();
        SaleItemDao saleItemDao = new SaleItemDao();
        StockMovementDao stockMovementDao = new StockMovementDao();

        CategoryService categoryService = new CategoryService(categoryDao);
        ProductService productService =
                new ProductService(productDao, categoryDao, stockMovementDao);
        SaleService saleService =
                new SaleService(productDao, saleDao, saleItemDao, stockMovementDao);
        UserService userService = new UserService(new UserDao());
        FXMLLoader loader = new FXMLLoader(
                requireResource(
                        "/com/inventory/view/login-view.fxml",
                        "login screen"));
        loader.setControllerFactory(controllerType -> {
            if (controllerType == LoginController.class) {
                return new LoginController(
                        userService,
                        categoryService,
                        productService,
                        saleService,
                        saleDao,
                        saleItemDao);
            }
            throw new IllegalStateException(
                    "No controller factory is configured for " + controllerType.getName());
        });
        Parent root = loader.load();

        Scene scene = new Scene(root, 480, 560);
        scene.getStylesheets().add(
                requireResource(
                        "/com/inventory/css/login.css",
                        "login stylesheet").toExternalForm());

        stage.setTitle("Inventory Management System");
        stage.setMinWidth(420);
        stage.setMinHeight(500);
        stage.setScene(scene);
        stage.show();
    }

    public static void main(String[] args) {
        launch(args);
    }

    @Override
    public void stop() {
        BackgroundTaskExecutor.shutdown();
    }

    public static URL requireResource(String resourcePath, String description)
            throws IOException {
        URL resource = App.class.getResource(resourcePath);
        if (resource == null) {
            throw new IOException(
                    "Missing application " + description + " resource: " + resourcePath);
        }
        return resource;
    }
}
