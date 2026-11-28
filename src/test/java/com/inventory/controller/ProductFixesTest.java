package com.inventory.controller;

import com.inventory.dao.CategoryDao;
import com.inventory.dao.PageResult;
import com.inventory.dao.ProductDao;
import com.inventory.dao.ProductSearchCriteria;
import com.inventory.model.Product;
import com.inventory.model.StockMovement;
import com.inventory.model.StockStatus;
import com.inventory.service.ProductService;
import com.inventory.service.CategoryService;
import com.inventory.service.StockMovementService.HistoryReadPermit;
import com.inventory.service.StockMovementService.WritePermit;
import com.inventory.util.PaginationComponent;
import com.inventory.util.ProductFilterComponent;
import javafx.application.Platform;
import javafx.scene.control.Button;
import javafx.scene.control.Label;
import javafx.scene.control.TableColumn;
import javafx.scene.control.TableView;

import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import com.inventory.model.Category;
import com.inventory.dao.StockMovementDao;
import java.lang.reflect.Proxy;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.Optional;
import java.sql.Connection;
import java.sql.SQLException;
import org.junit.jupiter.api.Test;

public final class ProductFixesTest {
    @Test
    void verifiesProductAuthorizationTransactionsAndPagination() throws Exception {
        java.lang.reflect.Constructor<AuthenticatedSession> sessionConstructor =
                AuthenticatedSession.class.getDeclaredConstructor(
                        long.class, String.class, String.class);
        require(!Modifier.isPublic(sessionConstructor.getModifiers()),
                "AuthenticatedSession constructor must not be publicly accessible.");
        ProductDao productDao = new ProductDao();
        ProductService service = new ProductService(
                transactionProductDao(new java.util.concurrent.atomic.AtomicReference<>()),
                inMemoryCategoryDao(),
                new GuardedStockMovementDao(),
                () -> {
                    throw unexpectedDatabaseAccess("ProductService connection provider");
                });

        expectSecurity(
                () -> service.createProduct(new Product()),
                "compatibility createProduct overload");
        expectSecurity(
                () -> service.updateProduct(new Product()),
                "compatibility updateProduct overload");
        expectSecurity(
                () -> service.deleteProduct(1),
                "compatibility deleteProduct overload");

        AuthenticatedSession user = new AuthenticatedSession(2, "regular", "USER");
        expectSecurity(
                () -> service.createProduct(user, new Product()),
                "USER product creation");
        expectSecurity(
                () -> service.updateProduct(user, new Product()),
                "USER product update");
        expectSecurity(
                () -> service.deleteProduct(user, 1),
                "USER product deletion");
        System.out.println("PASS: unauthorized product mutations are rejected.");

        AtomicBoolean movementCalled = new AtomicBoolean();
        AtomicBoolean zeroMovementCalled = new AtomicBoolean();
        java.util.concurrent.atomic.AtomicReference<Connection> productSaveConnection =
                new java.util.concurrent.atomic.AtomicReference<>();
        java.util.concurrent.atomic.AtomicReference<Connection> movementConnection =
                new java.util.concurrent.atomic.AtomicReference<>();
        ConnectionFixture failedReceipt = new ConnectionFixture(false, false, false);
        ProductDao transactionProductDao = transactionProductDao(productSaveConnection);
        StockMovementDao failingMovementDao = new StockMovementDao() {
            @Override
            public StockMovement save(
                    StockMovement movement, Connection connection, WritePermit permit)
                    throws SQLException {
                movementConnection.set(connection);
                movementCalled.set(true);
                throw new SQLException("Simulated initial stock insertion failure");
            }
        };
        CategoryDao inMemoryCategoryDao = inMemoryCategoryDao();
        AuthenticatedSession admin =
                new AuthenticatedSession(1, "admin", "ADMIN");
        Product positiveStockProduct = new Product(
                "Atomic product", "ATOMIC-1", 1,
                java.math.BigDecimal.ONE, java.math.BigDecimal.TEN, 5, 1);

        ProductService rollbackService = new ProductService(
                transactionProductDao,
                inMemoryCategoryDao,
                failingMovementDao,
                () -> failedReceipt.connection);
        expectSql(
                () -> rollbackService.createProduct(admin, positiveStockProduct),
                "movement failure rolls back product creation");
        require(failedReceipt.rolledBack.get(),
                "The transaction rollback method must be called.");
        require(movementCalled.get(), "Initial movement insertion must be attempted.");
        require(!failedReceipt.committed.get(),
                "The transaction must not commit after movement failure.");
        require(failedReceipt.commitCalls.get() == 0,
                "The transaction must not commit after movement failure.");
        require(productSaveConnection.get() != null,
                "The product DAO must receive a Connection.");
        require(movementConnection.get() != null,
                "The movement DAO must receive a Connection.");
        require(productSaveConnection.get() == movementConnection.get(),
                "Product insertion and initial movement must receive the same Connection.");
        require(failedReceipt.executedStatementContaining("INSERT INTO products") != null,
                "Product insertion must use the injected JDBC connection.");
        require(failedReceipt.executedStatementContaining("INSERT INTO stock_movements") == null,
                "The failed movement stub must not persist through another connection.");
        require(failedReceipt.autoCommitRestoreCalls.get() == 1
                        && failedReceipt.closed.get(),
                "A successful rollback restores auto-commit and closes the connection.");
        System.out.println("PASS: initial stock movement failure rolls back transaction.");

        verifyProductCreationTransactionCleanup(admin, inMemoryCategoryDao);

        ConnectionFixture zeroConnection = new ConnectionFixture(false, false, false);
        StockMovementDao zeroMovementDao = new GuardedStockMovementDao() {
            @Override
            public StockMovement save(
                    StockMovement movement, Connection connection, WritePermit permit)
                    throws SQLException {
                zeroMovementCalled.set(true);
                return super.save(movement, connection, permit);
            }
        };
        ProductService zeroService = new ProductService(
                transactionProductDao,
                inMemoryCategoryDao,
                zeroMovementDao,
                () -> zeroConnection.connection);
        Product zeroStockProduct = new Product(
                "Zero product", "ZERO-1", 1,
                java.math.BigDecimal.ONE, java.math.BigDecimal.TEN, 0, 1);
        Product zeroSaved = zeroService.createProduct(admin, zeroStockProduct);
        require(zeroSaved.getId() == 123,
                "Zero-quantity product creation should use the shared save path.");
        require(zeroConnection.committed.get() && zeroConnection.commitCalls.get() == 1,
                "Zero-quantity product creation should commit exactly once.");
        require(!zeroConnection.rolledBack.get(),
                "Zero-quantity product creation should not rollback.");
        require(!zeroMovementCalled.get(),
                "Zero initial quantity should not call initial movement DAO.");
        require(zeroConnection.executedStatementContaining("INSERT INTO products") != null,
                "Zero-quantity product should be saved through the injected connection.");
        require(zeroConnection.executedStatementContaining("INSERT INTO stock_movements") == null,
                "Zero initial quantity must not insert a stock movement.");
        require(zeroConnection.autoCommitRestoreCalls.get() == 1
                        && zeroConnection.closed.get(),
                "Zero-quantity product creation restores auto-commit and closes its connection.");
        System.out.println("PASS: zero initial quantity skips movement and commits.");

        expectArgument(
                () -> productDao.findPage(
                        new ProductSearchCriteria("", null, null), 0, 20),
                "page zero");
        expectArgument(
                () -> productDao.findPage(
                        new ProductSearchCriteria("", null, null), 1, 0),
                "zero page size");
        expectArgument(
                () -> productDao.findById(0, null),
                "invalid connection-aware product ID");
        expectArgument(
                () -> productDao.decreaseStock(1, 0, null),
                "non-positive stock deduction");
        expectArgument(
                () -> productDao.decreaseStock(0, 1, null),
                "invalid stock product ID");
        System.out.println("PASS: invalid pagination and DAO values are rejected.");

        java.util.concurrent.atomic.AtomicReference<Throwable> paginationFailure =
                new java.util.concurrent.atomic.AtomicReference<>();
        java.util.concurrent.CountDownLatch paginationLatch =
                new java.util.concurrent.CountDownLatch(1);
        java.util.concurrent.CountDownLatch pageRequestLatch =
                new java.util.concurrent.CountDownLatch(1);
        java.util.concurrent.CountDownLatch pageUiLatch =
                new java.util.concurrent.CountDownLatch(1);
        java.util.concurrent.atomic.AtomicInteger requestedPage =
                new java.util.concurrent.atomic.AtomicInteger();
        java.util.concurrent.atomic.AtomicInteger requestedPageSize =
                new java.util.concurrent.atomic.AtomicInteger();
        java.util.concurrent.atomic.AtomicReference<Thread> pageRequestThread =
                new java.util.concurrent.atomic.AtomicReference<>();
        AtomicBoolean pageRequestOnFxThread = new AtomicBoolean(true);
        AtomicBoolean pageUiOnFxThread = new AtomicBoolean();
        Platform.startup(() -> {
            try {
                PaginationComponent pagination = new PaginationComponent(20);
                pagination.setTotalItems(21);
                require(pagination.getTotalPages() == 2, "Pagination should have two pages.");
                pagination.reset();
                pagination.setTotalItems(20);
                require(pagination.getCurrentPage() == 1,
                        "Pagination should remain valid after item count changes.");
                expectArgument(
                        () -> pagination.setPageSize(0),
                        "invalid pagination component page size");
                System.out.println("PASS: pagination boundaries and page-size validation.");
                verifyPriceColumns();
                verifyProductPageSnapshot(
                        pageRequestLatch,
                        pageUiLatch,
                        requestedPage,
                        requestedPageSize,
                        pageRequestThread,
                        pageRequestOnFxThread,
                        pageUiOnFxThread);
            } catch (Throwable throwable) {
                paginationFailure.set(throwable);
            } finally {
                paginationLatch.countDown();
            }
        });
        paginationLatch.await(15, java.util.concurrent.TimeUnit.SECONDS);
        if (paginationFailure.get() == null) {
            require(pageRequestLatch.await(5, java.util.concurrent.TimeUnit.SECONDS),
                    "Product page loading should reach the service.");
            require(pageUiLatch.await(5, java.util.concurrent.TimeUnit.SECONDS),
                    "Product page results should update the UI.");
            require(requestedPage.get() == 10 && requestedPageSize.get() == 10,
                    "The page request should use values captured before background execution.");
            require(pageRequestThread.get() != null && !pageRequestOnFxThread.get(),
                    "Product page service calls must run off the JavaFX Application Thread.");
            require(pageUiOnFxThread.get(),
                    "Product page results must update the UI on the JavaFX Application Thread.");
        }
        Platform.exit();
        if (paginationFailure.get() != null) {
            throw new AssertionError("Pagination checks failed.", paginationFailure.get());
        }

        ProductDao escapeDao = new ProductDao();
        Method escapeMethod =
                ProductDao.class.getDeclaredMethod("escapeLike", String.class);
        escapeMethod.setAccessible(true);
        String escaped = (String) escapeMethod.invoke(escapeDao, "%_\\");
        require("%".equals("%"), "Placeholder check.");
        require(escaped.contains("\\%"), "Percent should be escaped.");
        require(escaped.contains("\\_"), "Underscore should be escaped.");
        require(escaped.contains("\\\\"), "Backslash should be escaped.");

        Method filterMethod =
                ProductDao.class.getDeclaredMethod(
                        "filterWhere", ProductSearchCriteria.class);
        filterMethod.setAccessible(true);
        String filter = (String) filterMethod.invoke(
                escapeDao,
                new ProductSearchCriteria("literal", null, StockStatus.IN_STOCK));
        require(filter.contains("ESCAPE '\\\\"), "Search SQL should contain explicit ESCAPE.");
        require(filter.contains("p.quantity > p.minimum_stock"),
                "Stock status SQL should be parameter-independent.");
        System.out.println("PASS: explicit LIKE escaping and stock filter SQL.");

        System.out.println("ProductFixesTest passed.");
    }

    private static void verifyProductCreationTransactionCleanup(
            AuthenticatedSession admin,
            CategoryDao categoryDao) throws Exception {
        java.util.concurrent.atomic.AtomicReference<Connection> saveConnection =
                new java.util.concurrent.atomic.AtomicReference<>();
        ProductDao productDao = transactionProductDao(saveConnection);
        StockMovementDao successfulMovementDao = new GuardedStockMovementDao();

        ConnectionFixture normalSuccess = new ConnectionFixture(false, false, false);
        Product normalProduct = new Product(
                "Normal product", "NORMAL-1", 1,
                java.math.BigDecimal.ONE, java.math.BigDecimal.TEN, 4, 1);
        Product normalResult = new ProductService(
                productDao, categoryDao, successfulMovementDao, () -> normalSuccess.connection)
                .createProduct(admin, normalProduct);
        require(normalResult.getId() == 123 && normalProduct.getId() == 123,
                "Normal product creation saves and returns the generated product ID.");
        require(normalSuccess.committed.get() && normalSuccess.commitCalls.get() == 1
                        && normalSuccess.rollbackCalls.get() == 0,
                "Normal product creation commits exactly once without rollback.");
        require(saveConnection.get() == normalSuccess.connection,
                "Product save uses the injected transaction connection.");
        SqlCall savedProduct = normalSuccess.executedStatementContaining("INSERT INTO products");
        SqlCall receipt = normalSuccess.executedStatementContaining("INSERT INTO stock_movements");
        require(savedProduct != null, "Product insert must execute through the proxy connection.");
        require(receipt != null, "Initial RECEIPT movement must execute through the proxy connection.");
        require("RECEIPT".equals(receipt.bindings.get(3))
                        && Integer.valueOf(4).equals(receipt.bindings.get(4))
                        && Integer.valueOf(0).equals(receipt.bindings.get(5))
                        && Integer.valueOf(4).equals(receipt.bindings.get(6)),
                "Initial movement records RECEIPT with the correct quantity transition.");
        require(Long.valueOf(123).equals(receipt.bindings.get(1))
                        && Long.valueOf(1).equals(receipt.bindings.get(2)),
                "Initial movement references the saved product and authenticated admin.");
        require(normalSuccess.autoCommitRestoreCalls.get() == 1
                        && normalSuccess.closed.get(),
                "Normal product creation restores auto-commit and closes its connection.");
        System.out.println("PASS: normal product creation commits and cleans up.");

        ConnectionFixture normalRollback = new ConnectionFixture(false, false, false);
        StockMovementDao failingMovementDao = failingMovementDao();
        Product rollbackProduct = newProduct("NORMAL-ROLLBACK-1");
        SQLException originalFailure = captureSql(() -> new ProductService(
                productDao, categoryDao, failingMovementDao,
                () -> normalRollback.connection).createProduct(admin, rollbackProduct));
        require("Simulated movement failure".equals(originalFailure.getMessage()),
                "Normal rollback preserves the original movement failure.");
        require(normalRollback.rolledBack.get()
                        && normalRollback.rollbackCalls.get() == 1
                        && normalRollback.commitCalls.get() == 0
                        && normalRollback.autoCommitRestoreCalls.get() == 1
                        && normalRollback.closed.get(),
                "Successful rollback restores auto-commit and closes its connection.");
        require(rollbackProduct.getId() == 0,
                "Normal rollback restores the original product ID.");
        System.out.println("PASS: normal rollback preserves failure and cleans up.");

        ConnectionFixture rollbackFailure = new ConnectionFixture(true, false, false);
        Product rollbackFailureProduct = newProduct("ROLLBACK-FAILURE-1");
        SQLException primaryFailure = captureSql(() -> new ProductService(
                productDao, categoryDao, failingMovementDao,
                () -> rollbackFailure.connection).createProduct(admin, rollbackFailureProduct));
        require("Simulated movement failure".equals(primaryFailure.getMessage()),
                "Rollback failure does not replace the primary transaction failure.");
        require(primaryFailure.getSuppressed().length == 1
                        && "Simulated rollback failure".equals(
                                primaryFailure.getSuppressed()[0].getMessage()),
                "Rollback failure is retained as a suppressed exception.");
        require(rollbackFailure.rolledBack.get()
                        && rollbackFailure.rollbackCalls.get() == 1
                        && rollbackFailure.commitCalls.get() == 0
                        && rollbackFailure.autoCommitRestoreCalls.get() == 0
                        && rollbackFailure.closed.get(),
                "Failed rollback skips auto-commit restoration but still closes the connection.");
        require(rollbackFailureProduct.getId() == 0,
                "Failed rollback restores the original product ID.");
        System.out.println("PASS: failed rollback preserves the primary error and skips restoration.");

        ConnectionFixture restoreFailure = new ConnectionFixture(false, true, false);
        Product restoreFailureProduct = newProduct("RESTORE-FAILURE-1");
        Product restoredResult = new ProductService(
                productDao, categoryDao, successfulMovementDao, () -> restoreFailure.connection)
                .createProduct(admin, restoreFailureProduct);
        require(restoredResult.getId() == 123 && restoreFailure.committed.get()
                        && restoreFailure.commitCalls.get() == 1,
                "Auto-commit restoration failure does not report a committed creation as failed.");
        require(restoreFailure.autoCommitRestoreCalls.get() == 1 && restoreFailure.closed.get(),
                "Connection close is still attempted after auto-commit restoration fails.");
        System.out.println("PASS: post-commit auto-commit restoration failure is logged, not thrown.");

        ConnectionFixture closeFailure = new ConnectionFixture(false, false, true);
        Product closeFailureProduct = newProduct("CLOSE-FAILURE-1");
        Product closedResult = new ProductService(
                productDao, categoryDao, successfulMovementDao, () -> closeFailure.connection)
                .createProduct(admin, closeFailureProduct);
        require(closedResult.getId() == 123 && closeFailure.committed.get()
                        && closeFailure.commitCalls.get() == 1,
                "Connection close failure does not report a committed creation as failed.");
        require(closeFailure.autoCommitRestoreCalls.get() == 1 && closeFailure.closed.get(),
                "Auto-commit restoration is attempted before connection close.");
        System.out.println("PASS: post-commit connection close failure is logged, not thrown.");
    }

    private static ProductDao transactionProductDao(
            java.util.concurrent.atomic.AtomicReference<Connection> saveConnection) {
        return new ProductDao() {
            @Override
            public Optional<Product> findByCode(String code) {
                return Optional.empty();
            }

            @Override
            public Product save(Product product, Connection connection) throws SQLException {
                saveConnection.set(connection);
                return super.save(product, connection);
            }

            @Override
            public List<Product> findAll() {
                throw unexpectedDatabaseAccess("ProductDao.findAll");
            }

            @Override
            public Optional<Product> findById(long id) {
                throw unexpectedDatabaseAccess("ProductDao.findById");
            }

            @Override
            public Optional<Product> findByIdForUpdate(long id, Connection connection) {
                throw unexpectedDatabaseAccess("ProductDao.findByIdForUpdate");
            }

            @Override
            public Optional<Product> findById(long id, Connection connection) {
                throw unexpectedDatabaseAccess("ProductDao.findById(Connection)");
            }

            @Override
            public List<Product> findByCategoryId(long categoryId) {
                throw unexpectedDatabaseAccess("ProductDao.findByCategoryId");
            }

            @Override
            public Product save(Product product) {
                throw unexpectedDatabaseAccess("ProductDao.save without transaction connection");
            }

            @Override
            public int changeStockQuantity(
                    long productId, int quantityChange, Connection connection) {
                throw unexpectedDatabaseAccess("ProductDao.changeStockQuantity");
            }

            @Override
            public boolean update(Product product) {
                throw unexpectedDatabaseAccess("ProductDao.update");
            }

            @Override
            public boolean update(Product product, Connection connection) {
                throw unexpectedDatabaseAccess("ProductDao.update(Connection)");
            }

            @Override
            public boolean decreaseStock(long productId, int quantity, Connection connection) {
                throw unexpectedDatabaseAccess("ProductDao.decreaseStock");
            }

            @Override
            public com.inventory.dao.PageResult findPage(
                    ProductSearchCriteria criteria, int page, int pageSize) {
                throw unexpectedDatabaseAccess("ProductDao.findPage");
            }

            @Override
            public long count(ProductSearchCriteria criteria) {
                throw unexpectedDatabaseAccess("ProductDao.count");
            }

            @Override
            public boolean deleteById(long id) {
                throw unexpectedDatabaseAccess("ProductDao.deleteById");
            }
        };
    }

    private static class GuardedStockMovementDao extends StockMovementDao {
        @Override
        public List<com.inventory.model.StockMovement> findAll(
                HistoryReadPermit permit) {
            throw unexpectedDatabaseAccess("StockMovementDao.findAll");
        }

        @Override
        public List<com.inventory.model.StockMovement> findByProductId(
                long productId, HistoryReadPermit permit) {
            throw unexpectedDatabaseAccess("StockMovementDao.findByProductId");
        }

        @Override
        public List<com.inventory.model.StockMovement> findBySaleId(
                long saleId, HistoryReadPermit permit) {
            throw unexpectedDatabaseAccess("StockMovementDao.findBySaleId");
        }
    }

    private static CategoryDao inMemoryCategoryDao() {
        return new CategoryDao() {
            @Override
            public Optional<Category> findById(long id) {
                return Optional.of(new Category(id, "Test"));
            }

            @Override
            public List<Category> findAll() {
                throw unexpectedDatabaseAccess("CategoryDao.findAll");
            }

            @Override
            public com.inventory.dao.CategoryPageResult findPage(
                    String query, int page, int pageSize) {
                throw unexpectedDatabaseAccess("CategoryDao.findPage");
            }

            @Override
            public com.inventory.dao.CategoryPageResult findPage(
                    String query,
                    int page,
                    int pageSize,
                    CategoryDao.SortField sortField,
                    CategoryDao.SortDirection sortDirection) {
                throw unexpectedDatabaseAccess("CategoryDao.findPage with sorting");
            }

            @Override
            public Optional<Category> findByName(String name) {
                throw unexpectedDatabaseAccess("CategoryDao.findByName");
            }

            @Override
            public Category save(Category category) {
                throw unexpectedDatabaseAccess("CategoryDao.save");
            }

            @Override
            public boolean update(Category category) {
                throw unexpectedDatabaseAccess("CategoryDao.update");
            }

            @Override
            public boolean deleteById(long id) {
                throw unexpectedDatabaseAccess("CategoryDao.deleteById");
            }
        };
    }

    private static AssertionError unexpectedDatabaseAccess(String method) {
        return new AssertionError(method + " must not access a database in this test.");
    }

    private static StockMovementDao failingMovementDao() {
        return new GuardedStockMovementDao() {
            @Override
            public StockMovement save(
                    StockMovement movement, Connection connection, WritePermit permit)
                    throws SQLException {
                throw new SQLException("Simulated movement failure");
            }
        };
    }

    private static Product newProduct(String code) {
        return new Product(
                "Transaction test product", code, 1,
                java.math.BigDecimal.ONE, java.math.BigDecimal.TEN, 4, 1);
    }

    private static SQLException captureSql(ThrowingOperation operation) throws Exception {
        try {
            operation.run();
        } catch (SQLException exception) {
            return exception;
        }
        throw new AssertionError("Operation did not throw SQLException.");
    }

    private static final class ConnectionFixture {
        private final AtomicBoolean rolledBack = new AtomicBoolean();
        private final AtomicBoolean committed = new AtomicBoolean();
        private final AtomicBoolean closed = new AtomicBoolean();
        private final AtomicInteger autoCommitRestoreCalls = new AtomicInteger();
        private final AtomicInteger commitCalls = new AtomicInteger();
        private final AtomicInteger rollbackCalls = new AtomicInteger();
        private final List<SqlCall> sqlCalls = new ArrayList<>();
        private final Connection connection;

        private ConnectionFixture(
                boolean rollbackFails,
                boolean autoCommitRestoreFails,
                boolean closeFails) {
            connection = (Connection) Proxy.newProxyInstance(
                    Connection.class.getClassLoader(),
                    new Class<?>[] {Connection.class},
                    (proxy, method, arguments) -> {
                        switch (method.getName()) {
                            case "getAutoCommit":
                                return true;
                            case "setAutoCommit":
                                if (Boolean.TRUE.equals(arguments[0])) {
                                    autoCommitRestoreCalls.incrementAndGet();
                                    if (autoCommitRestoreFails) {
                                        throw new SQLException(
                                                "Simulated auto-commit restoration failure");
                                    }
                                }
                                return null;
                            case "rollback":
                                rolledBack.set(true);
                                rollbackCalls.incrementAndGet();
                                if (rollbackFails) {
                                    throw new SQLException("Simulated rollback failure");
                                }
                                return null;
                            case "commit":
                                committed.set(true);
                                commitCalls.incrementAndGet();
                                return null;
                            case "close":
                                closed.set(true);
                                if (closeFails) {
                                    throw new SQLException("Simulated close failure");
                                }
                                return null;
                            case "prepareStatement":
                                return preparedStatement((String) arguments[0]);
                            default:
                                throw new UnsupportedOperationException(method.getName());
                        }
                    });
        }

        private PreparedStatement preparedStatement(String sql) {
            SqlCall sqlCall = new SqlCall(sql);
            sqlCalls.add(sqlCall);
            return (PreparedStatement) Proxy.newProxyInstance(
                    PreparedStatement.class.getClassLoader(),
                    new Class<?>[] {PreparedStatement.class},
                    (proxy, method, arguments) -> {
                        switch (method.getName()) {
                            case "setLong":
                            case "setInt":
                            case "setString":
                            case "setBigDecimal":
                                sqlCall.bindings.put((Integer) arguments[0], arguments[1]);
                                return null;
                            case "setNull":
                                sqlCall.bindings.put((Integer) arguments[0], null);
                                return null;
                            case "executeUpdate":
                                sqlCall.executed = true;
                                return 1;
                            case "getGeneratedKeys":
                                return generatedKeys(sql.contains("INSERT INTO products") ? 123 : 456);
                            case "close":
                                return null;
                            default:
                                throw new UnsupportedOperationException(method.getName());
                        }
                    });
        }

        private ResultSet generatedKeys(long generatedId) {
            AtomicBoolean hasNext = new AtomicBoolean(true);
            return (ResultSet) Proxy.newProxyInstance(
                    ResultSet.class.getClassLoader(),
                    new Class<?>[] {ResultSet.class},
                    (proxy, method, arguments) -> {
                        switch (method.getName()) {
                            case "next":
                                return hasNext.getAndSet(false);
                            case "getLong":
                                return generatedId;
                            case "close":
                                return null;
                            default:
                                throw new UnsupportedOperationException(method.getName());
                        }
                    });
        }

        private SqlCall executedStatementContaining(String sqlFragment) {
            for (SqlCall sqlCall : sqlCalls) {
                if (sqlCall.executed && sqlCall.sql.contains(sqlFragment)) {
                    return sqlCall;
                }
            }
            return null;
        }
    }

    private static final class SqlCall {
        private final String sql;
        private final Map<Integer, Object> bindings = new HashMap<>();
        private boolean executed;

        private SqlCall(String sql) {
            this.sql = sql;
        }
    }

    @SuppressWarnings("unchecked")
    private static void verifyPriceColumns() throws ReflectiveOperationException {
        Product product = new Product(
                "Price test", "PRICE-1", 1,
                new java.math.BigDecimal("46.00"),
                new java.math.BigDecimal("88.00"), 1, 0);
        ProductController controller = createPriceController(
                new AuthenticatedSession(1, "admin", "ADMIN"));
        TableColumn<Product, java.math.BigDecimal> purchaseColumn =
                (TableColumn<Product, java.math.BigDecimal>) getControllerField(
                        controller, "purchasePriceColumn");
        TableView<Product> adminTable =
                (TableView<Product>) getControllerField(controller, "productTable");
        require(adminTable.getColumns().contains(purchaseColumn),
                "ADMIN product table includes the purchase-price column.");
        TableColumn<Product, java.math.BigDecimal> sellingColumn =
                (TableColumn<Product, java.math.BigDecimal>) getControllerField(
                        controller, "sellingPriceColumn");
        java.math.BigDecimal purchasePrice = getColumnValue(purchaseColumn, product);
        java.math.BigDecimal sellingPrice = getColumnValue(sellingColumn, product);
        require(new java.math.BigDecimal("46.00").equals(purchasePrice),
                "Purchase price column must bind to the Product getter.");
        require(new java.math.BigDecimal("88.00").equals(sellingPrice),
                "Selling price column must bind to the Product getter.");
        require(purchaseColumn.getComparator().compare(
                        purchasePrice,
                        new java.math.BigDecimal("50.00")) < 0,
                "Price column sorting must remain numeric.");
        require("46.00".equals(ProductController.formatPrice(purchasePrice))
                        && "88.00".equals(ProductController.formatPrice(sellingPrice)),
                "Price cells must display two decimal places.");
        require(controller.formatProductDetails(product).contains("Purchase price: 46.00"),
                "ADMIN product details include purchase price.");

        ProductController userController = createPriceController(
                new AuthenticatedSession(2, "user", "USER"));
        TableView<Product> userTable =
                (TableView<Product>) getControllerField(userController, "productTable");
        TableColumn<Product, java.math.BigDecimal> userPurchaseColumn =
                (TableColumn<Product, java.math.BigDecimal>) getControllerField(
                        userController, "purchasePriceColumn");
        require(!userTable.getColumns().contains(userPurchaseColumn),
                "USER product table omits the purchase-price column.");
        require(!userController.formatProductDetails(product).contains("Purchase price"),
                "USER product details omit purchase price.");
        System.out.println("PASS: product price bindings, sorting, and formatting.");
    }

    private static void verifyProductPageSnapshot(
            java.util.concurrent.CountDownLatch pageRequestLatch,
            java.util.concurrent.CountDownLatch pageUiLatch,
            AtomicInteger requestedPage,
            AtomicInteger requestedPageSize,
            java.util.concurrent.atomic.AtomicReference<Thread> pageRequestThread,
            AtomicBoolean pageRequestOnFxThread,
            AtomicBoolean pageUiOnFxThread) throws ReflectiveOperationException {
        java.util.concurrent.atomic.AtomicReference<Runnable> queuedTask =
                new java.util.concurrent.atomic.AtomicReference<>();
        CategoryDao categoryDao = inMemoryCategoryDao();
        ProductService productService = new ProductService(
                new ProductDao(), categoryDao, new GuardedStockMovementDao()) {
            @Override
            public PageResult getProductsPage(
                    ProductSearchCriteria criteria, int page, int pageSize) {
                requestedPage.set(page);
                requestedPageSize.set(pageSize);
                pageRequestThread.set(Thread.currentThread());
                pageRequestOnFxThread.set(Platform.isFxApplicationThread());
                pageRequestLatch.countDown();
                return new PageResult(List.of(), 0);
            }
        };
        ProductController controller = new ProductController(
                productService,
                new CategoryService(categoryDao),
                new AuthenticatedSession(1, "admin", "ADMIN"),
                queuedTask::set);

        PaginationComponent pagination = new PaginationComponent(10);
        pagination.setTotalItems(100);
        fireButton(pagination, "Last");
        Label statusLabel = new Label();
        statusLabel.textProperty().addListener((observable, oldValue, newValue) -> {
            if ("0 products".equals(newValue)) {
                pageUiOnFxThread.set(Platform.isFxApplicationThread());
                pageUiLatch.countDown();
            }
        });
        setControllerField(controller, "productTable", new TableView<Product>());
        setControllerField(controller, "addButton", new Button());
        setControllerField(controller, "statusLabel", statusLabel);
        setControllerField(controller, "filters", new ProductFilterComponent());
        setControllerField(controller, "pagination", pagination);

        Method refresh = ProductController.class.getDeclaredMethod("refreshProducts");
        refresh.setAccessible(true);
        refresh.invoke(controller);

        pagination.setPageSize(5);
        pagination.setTotalItems(100);
        fireButton(pagination, "Last");
        Runnable task = queuedTask.get();
        require(task != null, "The product page task should be submitted.");
        Thread worker = new Thread(task, "product-page-test");
        worker.setDaemon(true);
        worker.start();
    }

    private static void fireButton(PaginationComponent pagination, String text) {
        pagination.getChildren().stream()
                .filter(node -> node instanceof Button button
                        && text.equals(button.getText()))
                .map(Button.class::cast)
                .findFirst()
                .orElseThrow()
                .fire();
    }

    private static ProductController createPriceController(AuthenticatedSession session)
            throws ReflectiveOperationException {
        CategoryDao categoryDao = inMemoryCategoryDao();
        ProductController controller = new ProductController(
                new ProductService(
                        transactionProductDao(
                                new java.util.concurrent.atomic.AtomicReference<>()),
                        categoryDao,
                        new GuardedStockMovementDao(),
                        () -> {
                            throw unexpectedDatabaseAccess(
                                    "ProductController test connection provider");
                        }),
                new CategoryService(categoryDao),
                session);
        TableView<Product> table = new TableView<>();
        setControllerField(controller, "productTable", table);
        TableColumn<Product, Number> id = new TableColumn<>();
        TableColumn<Product, String> name = new TableColumn<>();
        TableColumn<Product, String> code = new TableColumn<>();
        TableColumn<Product, String> category = new TableColumn<>();
        TableColumn<Product, java.math.BigDecimal> purchasePrice = new TableColumn<>();
        TableColumn<Product, java.math.BigDecimal> sellingPrice = new TableColumn<>();
        TableColumn<Product, Number> quantity = new TableColumn<>();
        TableColumn<Product, Number> minimumStock = new TableColumn<>();
        TableColumn<Product, String> stockStatus = new TableColumn<>();
        TableColumn<Product, Void> actions = new TableColumn<>();
        table.getColumns().setAll(
                id, name, code, category, purchasePrice, sellingPrice,
                quantity, minimumStock, stockStatus, actions);
        setControllerField(controller, "idColumn", id);
        setControllerField(controller, "nameColumn", name);
        setControllerField(controller, "codeColumn", code);
        setControllerField(controller, "categoryColumn", category);
        setControllerField(controller, "purchasePriceColumn", purchasePrice);
        setControllerField(controller, "sellingPriceColumn", sellingPrice);
        setControllerField(controller, "quantityColumn", quantity);
        setControllerField(controller, "minimumStockColumn", minimumStock);
        setControllerField(controller, "stockStatusColumn", stockStatus);
        setControllerField(controller, "actionsColumn", actions);

        java.lang.reflect.Method configureTable =
                ProductController.class.getDeclaredMethod("configureTable");
        configureTable.setAccessible(true);
        configureTable.invoke(controller);
        return controller;
    }

    private static java.math.BigDecimal getColumnValue(
            TableColumn<Product, java.math.BigDecimal> column, Product product) {
        return column.getCellValueFactory().call(
                new TableColumn.CellDataFeatures<>(null, column, product)).getValue();
    }

    private static void setControllerField(
            ProductController controller, String name, Object value)
            throws ReflectiveOperationException {
        java.lang.reflect.Field field =
                ProductController.class.getDeclaredField(name);
        field.setAccessible(true);
        field.set(controller, value);
    }

    private static Object getControllerField(ProductController controller, String name)
            throws ReflectiveOperationException {
        java.lang.reflect.Field field =
                ProductController.class.getDeclaredField(name);
        field.setAccessible(true);
        return field.get(controller);
    }

    private static void expectSecurity(ThrowingOperation operation, String checkName) {
        try {
            operation.run();
        } catch (SecurityException exception) {
            System.out.println("PASS: " + checkName + " rejects unauthorized access.");
            return;
        } catch (Throwable throwable) {
            throw new AssertionError(
                    checkName + " threw " + throwable.getClass().getName()
                            + " instead of SecurityException",
                    throwable);
        }
        throw new AssertionError(checkName + " did not reject unauthorized access.");
    }

    private static void expectArgument(ThrowingOperation operation, String checkName) {
        try {
            operation.run();
        } catch (IllegalArgumentException exception) {
            System.out.println("PASS: " + checkName + " is rejected.");
            return;
        } catch (Throwable throwable) {
            throw new AssertionError(
                    checkName + " threw " + throwable.getClass().getName()
                            + " instead of IllegalArgumentException",
                    throwable);
        }
        throw new AssertionError(checkName + " did not throw IllegalArgumentException.");
    }

    private static void expectSql(ThrowingOperation operation, String checkName) {
        try {
            operation.run();
        } catch (SQLException exception) {
            System.out.println("PASS: " + checkName + " is rejected.");
            return;
        } catch (Throwable throwable) {
            throw new AssertionError(
                    checkName + " threw " + throwable.getClass().getName()
                            + " instead of SQLException",
                    throwable);
        }
        throw new AssertionError(checkName + " did not throw SQLException.");
    }

    private static void require(boolean condition, String message) {
        if (!condition) {
            throw new AssertionError(message);
        }
    }

    @FunctionalInterface
    private interface ThrowingOperation {
        void run() throws Exception;
    }
}
