package remote

import (
	"bytes"
	"encoding/hex"
	"math/rand"
	"testing"
)

func TestCode(t *testing.T) {
	c := NewCode()
	if n, ok := NormalizeCode(" " + FormatCode(c) + "\n"); !ok || n != c {
		t.Fatalf("%q → %q, %v", c, n, ok)
	}
	if n, ok := NormalizeCode("oOiI-lL00-0000-0000-000b"); !ok || n != "0011110000000000000B" {
		t.Fatalf("got %q, %v", n, ok)
	}
	for _, bad := range []string{"", "ABCD", "UUUU-UUUU-UUUU-UUUU-UUUU", FormatCode(c) + "1"} {
		if _, ok := NormalizeCode(bad); ok {
			t.Errorf("%q accepted", bad)
		}
	}
}

func TestEncryptDecrypt(t *testing.T) {
	k := deriveKeys("0123456789ABCDEFGHJF")
	for _, size := range []int{0, 1, chunkSize - 21, chunkSize - 20, chunkSize, 3*chunkSize + 5} {
		book := make([]byte, size)
		rand.New(rand.NewSource(1)).Read(book)
		var enc bytes.Buffer
		if err := encrypt(&enc, k.key, "Dune – é.epub", bytes.NewReader(book)); err != nil {
			t.Fatal(err)
		}
		var out bytes.Buffer
		name, err := decrypt(&out, k.key, bytes.NewReader(enc.Bytes()))
		if err != nil || name != "Dune – é.epub" || !bytes.Equal(out.Bytes(), book) {
			t.Fatalf("size %d: %q, %v", size, name, err)
		}
		// Cut off anywhere (including between chunks), changed, or another key.
		for _, n := range []int{0, 10, 20, 21, 20 + chunkSize + 16, enc.Len() - 1} {
			if n < enc.Len() {
				if _, err := decrypt(&out, k.key, bytes.NewReader(enc.Bytes()[:n])); err == nil {
					t.Errorf("size %d: cut to %d bytes was accepted", size, n)
				}
			}
		}
		bad := bytes.Clone(enc.Bytes())
		bad[len(bad)-1] ^= 1
		if _, err := decrypt(&out, k.key, bytes.NewReader(bad)); !IsDamaged(err) {
			t.Errorf("size %d: a changed book was accepted", size)
		}
		if _, err := decrypt(&out, deriveKeys("another code").key, bytes.NewReader(enc.Bytes())); !IsDamaged(err) {
			t.Errorf("size %d: another key was accepted", size)
		}
	}
}

// The same values are checked in the iPhone and Android apps' tests, so all
// three agree.
func TestVectors(t *testing.T) {
	k := deriveKeys("0123456789ABCDEFGHJF")
	if k.box != "06504da6d8253c12d443e055b449ccc4" || k.token != "dheVv82a3VFEXjHbc5whRj9pzfJF98jXSOnE4QaWJ9s" ||
		hex.EncodeToString(k.key) != "8869c0615534b6afe7f5fb606471dadbd71d30afdfe3607b15021f0c078e82db" {
		t.Errorf("keys changed: %s %s %x", k.box, k.token, k.key)
	}
}
