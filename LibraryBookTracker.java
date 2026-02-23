import java.io.*;
import java.nio.file.*;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.*;

public class LibraryBookTracker {

    // Title 30 (left) | Author 20 (left) | ISBN 15 (left) | Copies 5 (right)
    private static final String HEADER_FORMAT = "%-30s %-20s %-15s %5s%n";
    private static final String ROW_FORMAT    = "%-30s %-20s %-15s %5d%n";

    private static final DateTimeFormatter TS_FORMAT =
            DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ss");

    // Stats
    private static int validRecords = 0;
    private static int errorsCount = 0;
    private static int searchResults = 0;
    private static int booksAdded = 0;

    private enum RunType { TITLE_SEARCH, ISBN_SEARCH, ADD, NONE }
    private static RunType runType = RunType.NONE;

    public static void main(String[] args) {
        File catalogFile = null;
        File errorLogFile = null;

        try {
            // 1) args length
            if (args.length < 2) {
                throw new InsufficientArgumentsException(
                        "Insufficient arguments. Usage: java LibraryBookTracker <catalogFile.txt> <operationArgument>");
            }

            // 2) catalog file must end with .txt
            String catalogPathArg = args[0];
            if (!catalogPathArg.toLowerCase().endsWith(".txt")) {
                throw new InvalidFileNameException("Catalog file must end with .txt");
            }

            // 3) ensure file exists (create dirs + empty file if needed)
            catalogFile = ensureCatalogFileExists(catalogPathArg);

            // 4) errors.log next to catalog file
            errorLogFile = new File(getDirectoryOrCurrent(catalogFile), "errors.log");

            // 5) read catalog lines (invalid lines logged, continue)
            List<Book> catalog = loadCatalog(catalogFile, errorLogFile);

            // 6) operation argument
            String op = args[1];

            if (isExactly13Digits(op)) {
                runType = RunType.ISBN_SEARCH;
                isbnSearch(catalog, op, errorLogFile);
            } else if (looksLikeRecord(op)) {
                runType = RunType.ADD;
                addBook(catalog, op, catalogFile, errorLogFile);
            } else {
                runType = RunType.TITLE_SEARCH;
                titleSearch(catalog, op);
            }

        } catch (BookCatalogException e) {
            if (errorLogFile != null) {
                errorsCount++;
                logError(errorLogFile, (args.length >= 2 ? args[1] : "(missing args[1])"), e);
            }
            System.out.println("Error: " + e.getMessage());

        } catch (IOException e) {
            if (errorLogFile != null) {
                errorsCount++;
                logError(errorLogFile, "I/O", e);
            }
            System.out.println("I/O Error: " + e.getMessage());

        } catch (Exception e) {
            if (errorLogFile != null) {
                errorsCount++;
                logError(errorLogFile, "Unexpected", e);
            }
            System.out.println("Unexpected Error: " + e.getMessage());

        } finally {
            printStatistics();
            System.out.println("Thank you for using the Library Book Tracker.");
        }
    }

    private static File ensureCatalogFileExists(String pathStr) throws IOException {
        Path path = Paths.get(pathStr);
        Path parent = path.getParent();

        if (parent != null && !Files.exists(parent)) {
            Files.createDirectories(parent);
        }
        if (!Files.exists(path)) {
            Files.createFile(path);
        }
        return path.toFile();
    }

    private static File getDirectoryOrCurrent(File f) {
        File dir = f.getParentFile();
        return (dir != null) ? dir : new File(".");
    }

    private static List<Book> loadCatalog(File catalogFile, File errorLogFile) throws IOException {
        List<Book> books = new ArrayList<>();

        try (BufferedReader br = new BufferedReader(new FileReader(catalogFile))) {
            String line;
            int lineNo = 0;

            while ((line = br.readLine()) != null) {
                lineNo++;
                String trimmed = line.trim();
                if (trimmed.isEmpty()) continue;

                try {
                    Book b = parseAndValidateLine(trimmed);
                    books.add(b);
                    validRecords++;
                } catch (BookCatalogException ex) {
                    errorsCount++;
                    logError(errorLogFile, trimmed, ex);
                }
            }
        }
        return books;
    }

    private static Book parseAndValidateLine(String line) throws BookCatalogException {
        String[] parts = line.split(":", -1);
        if (parts.length != 4) {
            throw new MalformedBookEntryException("Malformed entry. Expected Title:Author:ISBN:Copies");
        }

        String title = parts[0].trim();
        String author = parts[1].trim();
        String isbn = parts[2].trim();
        String copiesStr = parts[3].trim();

        if (title.isEmpty()) throw new MalformedBookEntryException("Title is empty");
        if (author.isEmpty()) throw new MalformedBookEntryException("Author is empty");
        if (!isExactly13Digits(isbn)) throw new InvalidISBNException("ISBN must be exactly 13 digits");

        int copies;
        try {
            copies = Integer.parseInt(copiesStr);
        } catch (NumberFormatException e) {
            throw new MalformedBookEntryException("Copies is not a valid integer");
        }
        if (copies <= 0) throw new MalformedBookEntryException("Copies must be > 0");

        return new Book(title, author, isbn, copies);
    }

    private static void titleSearch(List<Book> catalog, String keyword) {
        searchResults = 0;

        System.out.printf(HEADER_FORMAT, "Title", "Author", "ISBN", "Copies");
        String kw = keyword.trim().toLowerCase();

        for (Book b : catalog) {
            if (b.getTitle().toLowerCase().contains(kw)) {
                System.out.printf(ROW_FORMAT, b.getTitle(), b.getAuthor(), b.getIsbn(), b.getCopies());
                searchResults++;
            }
        }
    }

    private static void isbnSearch(List<Book> catalog, String isbn, File errorLogFile)
            throws DuplicateISBNException {

        List<Book> found = new ArrayList<>();
        for (Book b : catalog) {
            if (b.getIsbn().equals(isbn)) found.add(b);
        }

        if (found.size() > 1) {
            DuplicateISBNException ex = new DuplicateISBNException("More than one book found with ISBN: " + isbn);
            errorsCount++;
            logError(errorLogFile, isbn, ex);
            throw ex;
        }

        searchResults = (found.size() == 1) ? 1 : 0;

        System.out.printf(HEADER_FORMAT, "Title", "Author", "ISBN", "Copies");
        if (found.size() == 1) {
            Book b = found.get(0);
            System.out.printf(ROW_FORMAT, b.getTitle(), b.getAuthor(), b.getIsbn(), b.getCopies());
        }
    }

    private static void addBook(List<Book> catalog, String record, File catalogFile, File errorLogFile)
            throws BookCatalogException, IOException {

        Book newBook;
        try {
            newBook = parseAndValidateLine(record);
        } catch (BookCatalogException ex) {
            errorsCount++;
            logError(errorLogFile, record, ex);
            throw ex;
        }

        catalog.add(newBook);
        catalog.sort(Comparator.comparing(b -> b.getTitle().toLowerCase()));

        try (BufferedWriter bw = new BufferedWriter(new FileWriter(catalogFile, false))) {
            for (Book b : catalog) {
                bw.write(b.toFileLine());
                bw.newLine();
            }
        }

        booksAdded = 1;

        System.out.printf(HEADER_FORMAT, "Title", "Author", "ISBN", "Copies");
        System.out.printf(ROW_FORMAT, newBook.getTitle(), newBook.getAuthor(), newBook.getIsbn(), newBook.getCopies());
    }

    private static void logError(File errorLogFile, String offendingText, Exception ex) {
        String ts = LocalDateTime.now().format(TS_FORMAT);
        String exceptionPart = ex.getClass().getSimpleName() + ": " + (ex.getMessage() == null ? "" : ex.getMessage());

        String logLine = "[" + ts + "] " +
                "OFFENDING: \"" + offendingText + "\" " +
                "| " + exceptionPart;

        try (BufferedWriter bw = new BufferedWriter(new FileWriter(errorLogFile, true))) {
            bw.write(logLine);
            bw.newLine();
        } catch (IOException ignored) {}
    }

    private static void printStatistics() {
        System.out.println("Valid records processed: " + validRecords);

        if (runType == RunType.TITLE_SEARCH || runType == RunType.ISBN_SEARCH) {
            System.out.println("Search results: " + searchResults);
            System.out.println("Books added: 0");
        } else if (runType == RunType.ADD) {
            System.out.println("Search results: 0");
            System.out.println("Books added: " + booksAdded);
        } else {
            System.out.println("Search results: 0");
            System.out.println("Books added: 0");
        }

        System.out.println("Errors encountered: " + errorsCount);
    }

    private static boolean isExactly13Digits(String s) {
        return s != null && s.matches("\\d{13}");
    }

    private static boolean looksLikeRecord(String s) {
        if (s == null) return false;
        return s.split(":", -1).length == 4;
    }
}