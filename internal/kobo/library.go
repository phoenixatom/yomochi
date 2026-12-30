package kobo

import (
	"bytes"
	"fmt"
	"io"
	"net/url"
	"os"
	"strings"
	"sync"

	_ "modernc.org/sqlite"
)

// Library reads Nickel's database (read-only) and remembers the result until
// the database changes. Opening it costs far more than anything we ask of it,
// and it can't be kept open: an open file on the user storage would block USB
// mass storage.
type Library struct {
	path string

	mu    sync.Mutex
	state []byte // identifies the database contents behind books
	books []Book
}

// NewLibrary returns the library stored in the database at dbPath.
func NewLibrary(dbPath string) *Library { return &Library{path: dbPath} }

// all returns every book, including those only in the Kobo account. The
// result is shared: callers must not change it.
func (l *Library) all() ([]Book, error) {
	l.mu.Lock()
	defer l.mu.Unlock()
	// Taken before reading, so a change while reading is noticed next time.
	state := dbState(l.path)
	if state != nil && bytes.Equal(state, l.state) {
		return l.books, nil
	}
	books, err := readBooks(l.path)
	if err != nil {
		l.state, l.books = nil, nil
		return nil, err
	}
	l.state, l.books = state, books
	return books, nil
}

// Books returns the books on the Kobo (not those only in the Kobo account).
func (l *Library) Books() ([]Book, error) {
	all, err := l.all()
	if err != nil {
		return nil, err
	}
	books := make([]Book, 0, len(all))
	for _, b := range all {
		if b.onDevice() {
			books = append(books, b)
		}
	}
	return books, nil
}

// Book returns the book with the given ContentID.
func (l *Library) Book(id string) (Book, bool) {
	all, _ := l.all()
	for _, b := range all {
		if b.ID == id && b.onDevice() {
			return b, true
		}
	}
	return Book{}, false
}

// Files returns the sideloaded books keyed by path relative to root, e.g.
// "Books/Dune.epub". It returns nil when the database isn't available
// (off-device, USB mode).
func (l *Library) Files(root string) map[string]Book {
	all, err := l.all()
	if err != nil {
		return nil
	}
	prefix := "file://" + strings.TrimSuffix(root, "/") + "/"
	files := map[string]Book{}
	for _, b := range all {
		rel, ok := strings.CutPrefix(b.ID, prefix)
		if !ok {
			continue
		}
		if u, err := url.PathUnescape(rel); err == nil {
			rel = u
		}
		files[rel] = b
	}
	return files
}

// Highlights returns the highlights and notes in a book.
func (l *Library) Highlights(bookID string) ([]Highlight, error) {
	return Highlights(l.path, bookID)
}

func (b Book) onDevice() bool {
	return b.downloaded == "" || b.downloaded == "true" || b.downloaded == "1"
}

// dbState returns bytes that change whenever the database does, or nil when
// that can't be told (then nothing is cached).
//
// Nickel's database is in WAL mode, where a commit may leave the main file
// untouched. What every commit does change is the header of the WAL index
// (the -shm file, first 96 bytes), which is also what SQLite itself compares.
// Without a WAL, the main file's header has a change counter.
func dbState(path string) []byte {
	var state bytes.Buffer
	add := func(file string, header int64, stat bool) (size int64, ok bool) {
		f, err := os.Open(file)
		if err != nil {
			return 0, false
		}
		defer f.Close()
		fi, err := f.Stat()
		if err != nil {
			return 0, false
		}
		fmt.Fprintf(&state, "%s ", file)
		if stat {
			fmt.Fprintf(&state, "%d %d ", fi.Size(), fi.ModTime().UnixNano())
		}
		io.CopyN(&state, f, header)
		return fi.Size(), true
	}
	if _, ok := add(path, 100, true); !ok {
		return nil
	}
	wal, _ := add(path+"-wal", 32, true)
	// Only its contents: merely reading the database updates its time.
	if _, ok := add(path+"-shm", 96, false); !ok && wal > 0 {
		return nil
	}
	return state.Bytes()
}
