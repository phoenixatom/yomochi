package kobo

import (
	"database/sql"
	"os"
	"path/filepath"
	"testing"
)

func TestKoboLibrary(t *testing.T) {
	dir := t.TempDir()
	root := filepath.Join(dir, "lib")
	os.MkdirAll(filepath.Join(root, "Books"), 0o755)
	dbPath := filepath.Join(dir, "KoboReader.sqlite")
	db, err := sql.Open("sqlite", dbPath)
	if err != nil {
		t.Fatal(err)
	}
	db.Exec(`CREATE TABLE content (ContentID TEXT, ContentType INTEGER, Title TEXT, Attribution TEXT, ___PercentRead INTEGER)`)
	db.Exec(`INSERT INTO content VALUES
		('file://` + root + `/Books/Emma.kepub.epub', 6, 'Emma', 'Jane Austen', 42),
		('file://` + root + `/Books/Emma.kepub.epub!!c1', 9, 'Chapter 1', '', 0),
		('0f1e2d3c-store-book', 6, 'Store Book', 'Someone', 10)`)
	db.Close()

	lib := NewLibrary(dbPath).Files(root)
	e, ok := lib["Books/Emma.kepub.epub"]
	if !ok || e.Title != "Emma" || e.Author != "Jane Austen" || e.Progress != 42 || len(lib) != 1 {
		t.Fatalf("library = %+v", lib)
	}
}

// Changes must show up right away, including commits that stay in the WAL
// while Nickel has the database open, which don't touch the main file.
func TestLibrarySeesChanges(t *testing.T) {
	for _, mode := range []string{"WAL", "DELETE"} {
		dbPath := filepath.Join(t.TempDir(), "KoboReader.sqlite")
		nickel, err := sql.Open("sqlite", dbPath)
		if err != nil {
			t.Fatal(err)
		}
		defer nickel.Close()
		nickel.SetMaxOpenConns(1)
		exec := func(q string, args ...any) {
			t.Helper()
			if _, err := nickel.Exec(q, args...); err != nil {
				t.Fatal(err)
			}
		}
		exec("PRAGMA journal_mode=" + mode)
		exec(`CREATE TABLE content (ContentID TEXT, ContentType INTEGER, Title TEXT, ___PercentRead INTEGER)`)
		exec(`INSERT INTO content VALUES ('a', 6, 'Emma', 0)`)

		lib := NewLibrary(dbPath)
		for i := 1; i <= 200; i++ {
			exec(`UPDATE content SET ___PercentRead = ?`, i%100)
			if b, ok := lib.Book("a"); !ok || b.Progress != i%100 {
				t.Fatalf("%s: after change %d: %+v", mode, i, b)
			}
		}
		// Unchanged: the same books again, without reading the database,
		// whether or not Nickel has it open.
		for _, open := range []bool{true, false} {
			if !open {
				nickel.Close()
				lib.all() // closing may checkpoint, and reading recreates the WAL files
			}
			first, _ := lib.all()
			if second, _ := lib.all(); &first[0] != &second[0] {
				t.Fatalf("%s: unchanged database was read again (open: %v)", mode, open)
			}
		}
	}
}
