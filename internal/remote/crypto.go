// Package remote receives books sent from anywhere: they wait, encrypted, in a
// mailbox on the internet until the Kobo collects them. See docs/remote.md.
package remote

import (
	"bufio"
	"crypto/aes"
	"crypto/cipher"
	"crypto/hkdf"
	"crypto/rand"
	"crypto/sha256"
	"encoding/base64"
	"encoding/binary"
	"encoding/hex"
	"encoding/json"
	"errors"
	"io"
	"strings"
)

const (
	magic     = "YOM1"
	saltSize  = 16
	chunkSize = 1 << 20

	alphabet   = "0123456789ABCDEFGHJKMNPQRSTVWXYZ" // Crockford base32
	codeLength = 20
)

// NewCode returns a new random link code, normalized.
func NewCode() string {
	b := make([]byte, codeLength-1)
	rand.Read(b)
	for i := range b {
		b[i] = alphabet[b[i]&31]
	}
	return string(b) + string(checkDigit(string(b)))
}

// checkDigit is the last character of a code, so that typos are noticed
// instead of sending books to a mailbox nobody opens.
func checkDigit(s string) byte {
	sum := sha256.Sum256([]byte(s))
	return alphabet[sum[0]&31]
}

// NormalizeCode returns the code as used for keys, or false if it isn't one.
func NormalizeCode(s string) (string, bool) {
	var b strings.Builder
	for _, r := range strings.ToUpper(s) {
		switch {
		case r == 'O':
			r = '0'
		case r == 'I' || r == 'L':
			r = '1'
		case (r < '0' || r > '9') && (r < 'A' || r > 'Z'):
			continue
		}
		if !strings.ContainsRune(alphabet, r) {
			return "", false
		}
		b.WriteRune(r)
	}
	code := b.String()
	if len(code) != codeLength || code[codeLength-1] != checkDigit(code[:codeLength-1]) {
		return "", false
	}
	return code, true
}

// FormatCode groups a normalized code for reading: "ABCD-EFGH-…".
func FormatCode(code string) string {
	var parts []string
	for ; len(code) > 4; code = code[4:] {
		parts = append(parts, code[:4])
	}
	return strings.Join(append(parts, code), "-")
}

// keys are derived from a normalized link code.
type keys struct {
	box, token string
	key        []byte
}

func deriveKeys(code string) keys {
	token := derive([]byte(code), nil, "yomochi/1 token")
	sum := sha256.Sum256(token)
	return keys{
		box:   hex.EncodeToString(sum[:16]),
		token: base64.RawURLEncoding.EncodeToString(token),
		key:   derive([]byte(code), nil, "yomochi/1 key"),
	}
}

func derive(secret, salt []byte, info string) []byte {
	k, err := hkdf.Key(sha256.New, secret, salt, info, 32)
	if err != nil {
		panic(err) // only for absurd lengths
	}
	return k
}

func fileCipher(key, salt []byte) cipher.AEAD {
	block, err := aes.NewCipher(derive(key, salt, "yomochi/1 file"))
	if err != nil {
		panic(err)
	}
	gcm, err := cipher.NewGCM(block)
	if err != nil {
		panic(err)
	}
	return gcm
}

func nonce(chunk uint32, last bool) []byte {
	n := make([]byte, 12)
	binary.BigEndian.PutUint32(n[7:], chunk)
	if last {
		n[11] = 1
	}
	return n
}

// encrypt writes the encrypted form of a book.
func encrypt(w io.Writer, key []byte, name string, book io.Reader) error {
	salt := make([]byte, saltSize)
	rand.Read(salt)
	head, _ := json.Marshal(map[string]string{"name": name})
	head = append(binary.BigEndian.AppendUint16(nil, uint16(len(head))), head...)
	if _, err := io.WriteString(w, magic+string(salt)); err != nil {
		return err
	}
	return chunks(io.MultiReader(strings.NewReader(string(head)), book), chunkSize, func(n uint32, chunk []byte, last bool) error {
		_, err := w.Write(fileCipher(key, salt).Seal(nil, nonce(n, last), chunk, nil))
		return err
	})
}

var errCorrupt = errors.New("the book is damaged or was sent with another code")

// decrypt returns the book's name, then writes the book itself to w. Nothing
// that fails to authenticate is written, but the chunks before it are: on an
// error, throw away what was written.
func decrypt(w io.Writer, key []byte, r io.Reader) (name string, err error) {
	head := make([]byte, len(magic)+saltSize)
	if _, err := io.ReadFull(r, head); err != nil || string(head[:len(magic)]) != magic {
		return "", errCorrupt
	}
	gcm := fileCipher(key, head[len(magic):])
	err = chunks(r, chunkSize+gcm.Overhead(), func(n uint32, chunk []byte, last bool) error {
		plain, err := gcm.Open(chunk[:0], nonce(n, last), chunk, nil)
		if err != nil {
			return errCorrupt
		}
		if n == 0 {
			if len(plain) < 2 || len(plain) < 2+int(binary.BigEndian.Uint16(plain)) {
				return errCorrupt
			}
			size := 2 + int(binary.BigEndian.Uint16(plain))
			var meta struct {
				Name string `json:"name"`
			}
			if json.Unmarshal(plain[2:size], &meta) != nil {
				return errCorrupt
			}
			name, plain = meta.Name, plain[size:]
		}
		_, err = w.Write(plain)
		return err
	})
	return name, err
}

// chunks calls f with each size-byte piece of r; the last may be shorter.
func chunks(r io.Reader, size int, f func(n uint32, chunk []byte, last bool) error) error {
	br := bufio.NewReaderSize(r, 4096)
	buf := make([]byte, size)
	for n := uint32(0); ; n++ {
		got, err := io.ReadFull(br, buf)
		if err != nil && err != io.EOF && err != io.ErrUnexpectedEOF {
			return err
		}
		_, peek := br.Peek(1)
		if peek != nil && peek != io.EOF {
			return peek
		}
		last := peek == io.EOF
		if err := f(n, buf[:got], last); err != nil || last {
			return err
		}
	}
}
