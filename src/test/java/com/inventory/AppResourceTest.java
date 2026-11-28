package com.inventory;

import com.inventory.controller.LoginController;
import com.inventory.controller.MainController;
import com.inventory.controller.RegisterController;
import com.inventory.dao.CategoryDao;
import com.inventory.dao.ProductDao;
import com.inventory.dao.ReportDao;
import com.inventory.dao.SaleDao;
import com.inventory.dao.SaleItemDao;
import com.inventory.dao.StockMovementDao;
import com.inventory.dao.UserDao;
import com.inventory.service.CategoryService;
import com.inventory.service.ProductService;
import com.inventory.service.ReportService;
import com.inventory.service.SaleService;
import com.inventory.service.UserService;
import javafx.application.Platform;
import javafx.fxml.FXMLLoader;
import javafx.scene.Parent;

import java.io.IOException;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.net.URL;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import javax.xml.parsers.DocumentBuilderFactory;
import org.junit.jupiter.api.Test;
import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.NamedNodeMap;
import org.w3c.dom.Node;

public final class AppResourceTest {
    @Test
    void everyApplicationFxmlCssAndControllerReferenceResolves() throws Exception {
        Path viewDirectory = resourceDirectory("/com/inventory/view");
        Path cssDirectory = resourceDirectory("/com/inventory/css");

        List<Path> fxmlFiles = discoverFiles(viewDirectory, ".fxml");
        List<Path> cssFiles = discoverFiles(cssDirectory, ".css");
        require(!fxmlFiles.isEmpty(),
                "Every application FXML resource is discoverable.");
        require(!cssFiles.isEmpty(),
                "Every application CSS resource is discoverable.");

        for (Path fxmlFile : fxmlFiles) {
            Document document = parseFxml(fxmlFile);
            String controllerName = document.getDocumentElement()
                    .getAttribute("fx:controller");
            require(!controllerName.isBlank(),
                    "FXML declares a controller: " + fxmlFile.getFileName());
            Class<?> controllerClass =
                    Class.forName(controllerName, false, App.class.getClassLoader());
            require(App.requireResource(
                            "/com/inventory/view/" + fxmlFile.getFileName(),
                            "FXML screen") != null,
                    "FXML resolves from the classpath: " + fxmlFile.getFileName());
            validateFxBindings(document, fxmlFile, controllerClass);
        }

        for (Path cssFile : cssFiles) {
            require(Files.isRegularFile(cssFile),
                    "Discovered CSS exists: " + cssFile.getFileName());
            require(App.requireResource(
                            "/com/inventory/css/" + cssFile.getFileName(),
                            "application stylesheet") != null,
                    "Discovered CSS resolves from the classpath: "
                            + cssFile.getFileName());
        }

        ResourceReferences references = discoverJavaResourceReferences();
        validateSourceReferences(references.fxmlPaths, fxmlFiles, "FXML");
        validateSourceReferences(references.cssPaths, cssFiles, "CSS");

        validateFxmlStylesheetReferences(fxmlFiles);
        validateSafeFxmlLoadingPaths();

        try {
            App.requireResource("/com/inventory/view/missing-view.fxml", "missing screen");
            throw new AssertionError("Missing startup resource should be rejected.");
        } catch (IOException exception) {
            require(exception.getMessage().contains("Missing application missing screen resource"),
                    "Missing resource reports a clear application diagnostic.");
        }
    }

    private static Path resourceDirectory(String resourcePath) throws Exception {
        URL resource = App.class.getResource(resourcePath);
        require(resource != null,
                "Resource directory resolves: " + resourcePath);
        require("file".equals(resource.toURI().getScheme()),
                "Tests run against the classpath file directory: " + resourcePath);
        return Path.of(resource.toURI());
    }

    private static Document parseFxml(Path fxmlFile) throws Exception {
        DocumentBuilderFactory factory = DocumentBuilderFactory.newInstance();
        factory.setNamespaceAware(true);
        Document document = factory.newDocumentBuilder().parse(fxmlFile.toFile());
        document.getDocumentElement().normalize();
        return document;
    }

    private static List<Path> discoverFiles(Path directory, String suffix)
            throws IOException {
        try (Stream<Path> paths = Files.walk(directory)) {
            return paths.filter(Files::isRegularFile)
                    .filter(path -> path.getFileName().toString().endsWith(suffix))
                    .sorted()
                    .toList();
        }
    }

    private static void validateFxBindings(
            Document document, Path fxmlFile, Class<?> controllerClass) {
        List<String> fxIds = new ArrayList<>();
        List<String> handlers = new ArrayList<>();
        collectFxBindings(document.getDocumentElement(), fxIds, handlers);

        for (String fxId : fxIds) {
            require(hasField(controllerClass, fxId),
                    "FXML fx:id '" + fxId + "' matches a controller field in "
                            + controllerClass.getName()
                            + " (" + fxmlFile.getFileName() + ").");
        }
        for (String handler : handlers) {
            require(hasMethod(controllerClass, handler),
                    "FXML handler #" + handler + " matches a controller method in "
                            + controllerClass.getName()
                            + " (" + fxmlFile.getFileName() + ").");
        }
    }

    private static void collectFxBindings(
            Element element, List<String> fxIds, List<String> handlers) {
        String fxId = element.getAttribute("fx:id");
        if (!fxId.isBlank()) {
            fxIds.add(fxId);
        }
        NamedNodeMap attributes = element.getAttributes();
        for (int index = 0; index < attributes.getLength(); index++) {
            Node attribute = attributes.item(index);
            if ("onAction".equals(attribute.getLocalName())
                    || "onAction".equals(attribute.getNodeName())) {
                String value = attribute.getNodeValue();
                if (value != null && value.startsWith("#")) {
                    handlers.add(value.substring(1));
                }
            }
        }
        for (Node child = element.getFirstChild();
             child != null;
             child = child.getNextSibling()) {
            if (child instanceof Element childElement) {
                collectFxBindings(childElement, fxIds, handlers);
            }
        }
    }

    private static boolean hasField(Class<?> type, String fieldName) {
        for (Class<?> current = type; current != null; current = current.getSuperclass()) {
            for (Field field : current.getDeclaredFields()) {
                if (field.getName().equals(fieldName)) {
                    return true;
                }
            }
        }
        return false;
    }

    private static boolean hasMethod(Class<?> type, String methodName) {
        for (Class<?> current = type; current != null; current = current.getSuperclass()) {
            for (Method method : current.getDeclaredMethods()) {
                if (method.getName().equals(methodName)) {
                    return true;
                }
            }
        }
        return false;
    }

    private record ResourceReferences(Set<String> fxmlPaths, Set<String> cssPaths) {
    }

    private static ResourceReferences discoverJavaResourceReferences()
            throws IOException {
        Path javaSourceDirectory = Path.of("src/main/java");
        require(Files.isDirectory(javaSourceDirectory),
                "Java source directory is available for resource reference cross-checking.");

        Pattern resourcePattern = Pattern.compile(
                "/com/inventory/(?:view/[^\"']+\\.fxml|css/[^\"']+\\.css)");
        Set<String> fxmlPaths = new HashSet<>();
        Set<String> cssPaths = new HashSet<>();
        try (Stream<Path> paths = Files.walk(javaSourceDirectory)) {
            for (Path sourceFile : paths
                    .filter(Files::isRegularFile)
                    .filter(path -> path.getFileName().toString().endsWith(".java"))
                    .toList()) {
                Matcher matcher = resourcePattern.matcher(Files.readString(sourceFile));
                while (matcher.find()) {
                    String resourcePath = matcher.group();
                    if (resourcePath.contains("/view/")) {
                        fxmlPaths.add(resourcePath);
                    } else {
                        cssPaths.add(resourcePath);
                    }
                }
            }
        }
        require(!fxmlPaths.isEmpty(),
                "Java source contains discoverable FXML references.");
        require(!cssPaths.isEmpty(),
                "Java source contains discoverable CSS references.");
        return new ResourceReferences(fxmlPaths, cssPaths);
    }

    private static void validateSourceReferences(
            Set<String> sourcePaths, List<Path> discoveredFiles, String resourceType)
            throws IOException {
        Set<String> discoveredNames = new HashSet<>();
        for (Path file : discoveredFiles) {
            discoveredNames.add(file.getFileName().toString());
        }
        for (String sourcePath : sourcePaths) {
            String fileName = Path.of(sourcePath).getFileName().toString();
            require(discoveredNames.contains(fileName),
                    resourceType + " reference resolves to a discovered file: "
                            + sourcePath);
            require(App.requireResource(
                            sourcePath,
                            resourceType + " resource") != null,
                    resourceType + " source reference exists on the classpath: "
                            + sourcePath);
        }
    }

    private static void validateFxmlStylesheetReferences(List<Path> fxmlFiles)
            throws Exception {
        for (Path fxmlFile : fxmlFiles) {
            Document document = parseFxml(fxmlFile);
            validateStylesheetNodes(document.getDocumentElement(), fxmlFile);
        }
    }

    private static void validateStylesheetNodes(Element element, Path fxmlFile)
            throws IOException {
        NamedNodeMap attributes = element.getAttributes();
        for (int index = 0; index < attributes.getLength(); index++) {
            String value = attributes.item(index).getNodeValue();
            if (value != null && value.contains(".css")) {
                require(value.startsWith("@")
                                || value.startsWith("/com/inventory/css/"),
                        "CSS reference in " + fxmlFile.getFileName()
                                + " uses a supported application path: " + value);
                if (value.startsWith("/")) {
                    require(App.requireResource(value, "FXML stylesheet") != null,
                            "FXML stylesheet reference exists: " + value);
                } else if (value.startsWith("@")) {
                    String cssName = value.substring(1);
                    require(App.requireResource(
                                    "/com/inventory/css/" + cssName,
                                    "FXML stylesheet") != null,
                            "FXML stylesheet reference exists: " + cssName);
                }
            }
        }
        for (Node child = element.getFirstChild();
             child != null;
             child = child.getNextSibling()) {
            if (child instanceof Element childElement) {
                validateStylesheetNodes(childElement, fxmlFile);
            }
        }
    }

    private static void validateSafeFxmlLoadingPaths() throws Exception {
        CountDownLatch toolkitStarted = new CountDownLatch(1);
        try {
            Platform.startup(toolkitStarted::countDown);
        } catch (IllegalStateException exception) {
            toolkitStarted.countDown();
        }
        require(toolkitStarted.await(10, TimeUnit.SECONDS),
                "JavaFX toolkit should start for safe FXML loading.");

        CountDownLatch loaded = new CountDownLatch(1);
        AtomicReference<Throwable> failure = new AtomicReference<>();
        Platform.runLater(() -> {
            try {
                loadSafeFxml(
                        "/com/inventory/view/login-view.fxml",
                        LoginController.class,
                        null);
                loadSafeFxml(
                        "/com/inventory/view/register-view.fxml",
                        RegisterController.class,
                        null);
                loadSafeFxml(
                        "/com/inventory/view/main-view.fxml",
                        MainController.class,
                        null);
                System.out.println(
                        "PASS: Login, registration and main FXML loaded with application factories.");
                System.out.println(
                        "PASS: Product, category, sales, users and reports FXML use "
                                + "structural validation because initialization may access the database.");
            } catch (Throwable exception) {
                failure.set(exception);
            } finally {
                loaded.countDown();
            }
        });
        require(loaded.await(10, TimeUnit.SECONDS),
                "Safe FXML loading should complete.");
        if (failure.get() != null) {
            throw new AssertionError(
                    "Application FXML/constructor/factory loading failed.",
                    failure.get());
        }
    }

    private static void loadSafeFxml(
            String resourcePath, Class<?> expectedControllerClass, Object unused)
            throws Exception {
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
        ReportService reportService = new ReportService(new ReportDao());

        FXMLLoader loader = new FXMLLoader(App.requireResource(
                resourcePath, "safe FXML"));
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
            if (controllerType == RegisterController.class) {
                return new RegisterController(
                        userService,
                        categoryService,
                        productService,
                        saleService,
                        saleDao,
                        saleItemDao);
            }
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
                    "Unexpected controller factory target: " + controllerType.getName());
        });
        Parent root = loader.load();
        require(root != null,
                "FXML loaded successfully: " + resourcePath);
        Object controller = loader.getController();
        require(expectedControllerClass.isInstance(controller),
                "FXML controller construction produced "
                        + expectedControllerClass.getName()
                        + " for " + resourcePath);
        if (controller instanceof MainController mainController) {
            require(readField(mainController, "authenticatedSession") == null
                            && readField(mainController, "currentDashboardController") == null,
                    "Structural Main FXML loading does not open an authenticated Dashboard.");
        }
    }

    private static Object readField(Object target, String fieldName) throws Exception {
        Field field = target.getClass().getDeclaredField(fieldName);
        field.setAccessible(true);
        return field.get(target);
    }

    private static void require(boolean condition, String message) {
        if (!condition) {
            throw new AssertionError(message);
        }
    }
}
