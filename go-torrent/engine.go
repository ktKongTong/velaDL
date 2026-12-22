package gotorrent

import (
	"bytes"
	"context"
	"encoding/base64"
	"encoding/json"
	"errors"
	"fmt"
	"io"
	"net"
	"net/http"
	"os"
	"path/filepath"
	"strconv"
	"strings"
	"sync"
	"time"

	"github.com/anacrolix/dht/v2"
	g "github.com/anacrolix/generics"
	"github.com/anacrolix/torrent"
	"github.com/anacrolix/torrent/metainfo"
	"github.com/anacrolix/torrent/storage"
	"github.com/anacrolix/torrent/types"
	"golang.org/x/time/rate"
)

const (
	headPlayableBytes = int64(8 * 1024 * 1024)
	tailPlayableBytes = int64(2 * 1024 * 1024)
	defaultReadahead  = int64(12 * 1024 * 1024)
)

type parsedFileJSON struct {
	Index     int    `json:"index"`
	Path      string `json:"path"`
	SizeBytes int64  `json:"sizeBytes"`
	IsVideo   bool   `json:"isVideo"`
}

type parsedMetadataJSON struct {
	InfoHash      string           `json:"infoHash"`
	Title         string           `json:"title"`
	TotalBytes    int64            `json:"totalBytes"`
	TorrentBase64 string           `json:"torrentBase64"`
	Files         []parsedFileJSON `json:"files"`
}

type statusFileJSON struct {
	Index           int    `json:"index"`
	Path            string `json:"path"`
	SizeBytes       int64  `json:"sizeBytes"`
	DownloadedBytes int64  `json:"downloadedBytes"`
	Selected        bool   `json:"selected"`
	IsVideo         bool   `json:"isVideo"`
	Playable        bool   `json:"playable"`
}

type taskStatusJSON struct {
	HasMetadata      bool             `json:"hasMetadata"`
	Title            string           `json:"title"`
	TotalBytes       int64            `json:"totalBytes"`
	DownloadedBytes  int64            `json:"downloadedBytes"`
	DownloadSpeedBps int64            `json:"downloadSpeedBps"`
	UploadSpeedBps   int64            `json:"uploadSpeedBps"`
	Peers            int              `json:"peers"`
	IsFinished       bool             `json:"isFinished"`
	IsSeeding        bool             `json:"isSeeding"`
	ErrorMessage     string           `json:"errorMessage,omitempty"`
	Files            []statusFileJSON `json:"files"`
}

type managedTask struct {
	infoHash        string
	torrent         *torrent.Torrent
	saveDir         string
	selectedIndices map[int]bool
	sequential      bool
	paused          bool
	previewOnly     bool
	errMsg          string
	lastSampleMs    int64
	lastReadBytes   int64
	lastWriteBytes  int64
	dlSpeedBps      int64
	ulSpeedBps      int64
	lastBoostedVer  bool
}

type streamCursor struct {
	mu      sync.Mutex
	reader  torrent.Reader
	offset  int64
	cancel  context.CancelFunc
	closed  bool
}

type engine struct {
	mu              sync.Mutex
	client          *torrent.Client
	pieceCompletion storage.PieceCompletion
	metaDir         string
	defaultSaveDir  string
	listenPort      int
	disableIPv6     bool
	disableUTP      bool
	noDHT           bool
	maxConns        int
	dlLimitKbps     int
	ulLimitKbps     int
	forceEncryption bool
	extraTrackers   []string
	dhtNodes        []string

	globalDlLimiter *rate.Limiter
	globalUlLimiter *rate.Limiter

	tasks   map[string]*managedTask
	cursors map[string]*streamCursor

	priorityHash string
	burstYield   bool
}

var eng = &engine{
	maxConns: 500,
	tasks:    make(map[string]*managedTask),
	cursors:  make(map[string]*streamCursor),
}

// Start initializes or reconfigures the anacrolix/torrent client.
func Start(
	metaDir string,
	defaultSaveDir string,
	listenPort int,
	disableIPv6 bool,
	disableUTP bool,
	noDHT bool,
	maxConns int,
	dlLimitKbps int,
	ulLimitKbps int,
	forceEncryption bool,
	extraTrackersCsv string,
	dhtNodesCsv string,
) error {
	eng.mu.Lock()
	defer eng.mu.Unlock()

	if maxConns < 50 {
		maxConns = 50
	} else if maxConns > 2000 {
		maxConns = 2000
	}

	eng.metaDir = metaDir
	eng.defaultSaveDir = defaultSaveDir
	eng.listenPort = listenPort
	eng.disableIPv6 = disableIPv6
	eng.disableUTP = disableUTP
	eng.noDHT = noDHT
	eng.maxConns = maxConns
	eng.dlLimitKbps = dlLimitKbps
	eng.ulLimitKbps = ulLimitKbps
	eng.forceEncryption = forceEncryption
	eng.extraTrackers = splitCSV(extraTrackersCsv)
	eng.dhtNodes = splitCSV(dhtNodesCsv)

	if eng.client != nil {
		eng.applyRateLimitersLocked()
		return nil
	}

	if err := os.MkdirAll(metaDir, 0o755); err != nil {
		return err
	}
	if err := os.MkdirAll(defaultSaveDir, 0o755); err != nil {
		return err
	}

	pc, err := storage.NewBoltPieceCompletion(metaDir)
	if err != nil {
		pc = storage.NewMapPieceCompletion()
	}
	eng.pieceCompletion = pc

	cfg := torrent.NewDefaultClientConfig()
	cfg.DataDir = defaultSaveDir
	cfg.DefaultStorage = storage.NewFileOpts(storage.NewFileClientOpts{
		ClientBaseDir:   defaultSaveDir,
		PieceCompletion: pc,
		DisableMmap:     true,
		UsePartFiles:    g.Some(false),
		KeepFileModes:   true,
	})
	if listenPort > 0 {
		cfg.ListenPort = listenPort
	} else {
		cfg.ListenPort = 0
	}
	cfg.DisableIPv6 = disableIPv6
	cfg.DisableUTP = disableUTP
	cfg.NoDHT = noDHT
	cfg.Seed = true
	cfg.AcceptPeerConnections = true
	cfg.DisableWebseeds = false
	cfg.StealRequestGrace = 120 * time.Millisecond
	cfg.EstablishedConnsPerTorrent = maxConns
	cfg.HalfOpenConnsPerTorrent = 40
	cfg.TotalHalfOpenConns = 120
	cfg.TorrentPeersHighWater = maxConns * 2
	cfg.TorrentPeersLowWater = maxConns / 4
	cfg.NominalDialTimeout = 8 * time.Second
	cfg.MinDialTimeout = 3 * time.Second
	cfg.PieceHashersPerTorrent = 4
	if forceEncryption {
		cfg.HeaderObfuscationPolicy = torrent.HeaderObfuscationPolicy{
			RequirePreferred: true,
			Preferred:        true,
		}
	} else {
		cfg.HeaderObfuscationPolicy = torrent.HeaderObfuscationPolicy{
			RequirePreferred: false,
			Preferred:        true,
		}
	}
	if len(eng.dhtNodes) > 0 {
		nodes := append([]string(nil), eng.dhtNodes...)
		cfg.DhtStartingNodes = func(network string) dht.StartingNodesGetter {
			return func() ([]dht.Addr, error) {
				var out []dht.Addr
				for _, n := range nodes {
					if udpAddr, err := net.ResolveUDPAddr("udp", n); err == nil {
						out = append(out, dht.NewAddr(udpAddr))
					}
				}
				if len(out) == 0 {
					return dht.GlobalBootstrapAddrs(network)
				}
				return out, nil
			}
		}
	}

	eng.globalDlLimiter = newLimiter(dlLimitKbps)
	eng.globalUlLimiter = newLimiter(ulLimitKbps)
	if eng.globalDlLimiter != nil {
		cfg.DownloadRateLimiter = eng.globalDlLimiter
	}
	if eng.globalUlLimiter != nil {
		cfg.UploadRateLimiter = eng.globalUlLimiter
	}

	cl, err := torrent.NewClient(cfg)
	if err != nil {
		if pc != nil {
			_ = pc.Close()
			eng.pieceCompletion = nil
		}
		return err
	}
	eng.client = cl
	return nil
}

// Stop closes the anacrolix/torrent client and all active stream cursors.
func Stop() {
	eng.mu.Lock()
	cursors := eng.cursors
	eng.cursors = make(map[string]*streamCursor)
	tasks := eng.tasks
	eng.tasks = make(map[string]*managedTask)
	cl := eng.client
	eng.client = nil
	pc := eng.pieceCompletion
	eng.pieceCompletion = nil
	eng.priorityHash = ""
	eng.burstYield = false
	eng.mu.Unlock()

	for _, c := range cursors {
		c.closeAll()
	}
	for _, mt := range tasks {
		if mt.torrent != nil {
			mt.torrent.Drop()
		}
	}
	if cl != nil {
		cl.Close()
	}
	if pc != nil {
		_ = pc.Close()
	}
}

func IsRunning() bool {
	eng.mu.Lock()
	defer eng.mu.Unlock()
	return eng.client != nil
}

func UpdateLimits(maxConns int, dlLimitKbps int, ulLimitKbps int) {
	eng.mu.Lock()
	defer eng.mu.Unlock()
	if maxConns < 50 {
		maxConns = 50
	} else if maxConns > 2000 {
		maxConns = 2000
	}
	eng.maxConns = maxConns
	eng.dlLimitKbps = dlLimitKbps
	eng.ulLimitKbps = ulLimitKbps
	eng.applyRateLimitersLocked()
	eng.applyPlaybackPriorityLocked()
}

func DhtNodeCount() int64 {
	eng.mu.Lock()
	cl := eng.client
	eng.mu.Unlock()
	if cl == nil {
		return 0
	}
	var total int64
	for _, srv := range cl.DhtServers() {
		if st, ok := srv.Stats().(dht.ServerStats); ok {
			total += int64(st.Nodes)
		}
	}
	return total
}

func FetchMagnetMetadata(magnetUri string, timeoutMs int64, extraTrackersCsv string) (string, error) {
	eng.mu.Lock()
	cl := eng.client
	metaDir := eng.metaDir
	trackers := mergeUnique(eng.extraTrackers, splitCSV(extraTrackersCsv))
	eng.mu.Unlock()

	if cl == nil {
		return "", errors.New("anacrolix client not started")
	}
	spec, err := torrent.TorrentSpecFromMagnetUri(magnetUri)
	if err != nil {
		return "", err
	}
	hash := strings.ToLower(spec.InfoHash.HexString())

	eng.mu.Lock()
	existing := eng.tasks[hash]
	eng.mu.Unlock()

	var t *torrent.Torrent
	var tempPreview bool
	if existing != nil && existing.torrent != nil {
		t = existing.torrent
	} else {
		if len(trackers) > 0 {
			spec.Trackers = append(spec.Trackers, trackers)
		}
		tmpDir := filepath.Join(metaDir, "preview_tmp")
		_ = os.MkdirAll(tmpDir, 0o755)
		spec.Storage = storage.NewFileOpts(storage.NewFileClientOpts{
			ClientBaseDir:   tmpDir,
			PieceCompletion: storage.NewMapPieceCompletion(),
			DisableMmap:     true,
			UsePartFiles:    g.Some(false),
		})
		spec.DisallowDataDownload = true
		spec.DisallowDataUpload = true
		added, isNew, addErr := cl.AddTorrentSpec(spec)
		if addErr != nil {
			return "", addErr
		}
		t = added
		tempPreview = isNew
		if tempPreview {
			defer t.Drop()
		}
	}

	if timeoutMs <= 0 {
		timeoutMs = 25_000
	}
	select {
	case <-t.GotInfo():
	case <-time.After(time.Duration(timeoutMs) * time.Millisecond):
		return "", errors.New("磁力元数据解析超时")
	}

	return serializeTorrentInfo(t, hash)
}

func ParseTorrentBytes(torrentBytes []byte) (string, error) {
	mi, err := metainfo.Load(bytes.NewReader(torrentBytes))
	if err != nil {
		return "", err
	}
	info, err := mi.UnmarshalInfo()
	if err != nil {
		return "", err
	}
	hash := strings.ToLower(mi.HashInfoBytes().HexString())
	files := make([]parsedFileJSON, 0, len(info.UpvertedFiles()))
	for idx, fi := range info.UpvertedFiles() {
		rel := strings.Join(fi.BestPath(), "/")
		files = append(files, parsedFileJSON{
			Index:     idx,
			Path:      rel,
			SizeBytes: fi.Length,
			IsVideo:   isVideoName(rel),
		})
	}
	out := parsedMetadataJSON{
		InfoHash:      hash,
		Title:         info.BestName(),
		TotalBytes:    info.TotalLength(),
		TorrentBase64: base64.StdEncoding.EncodeToString(torrentBytes),
		Files:         files,
	}
	b, err := json.Marshal(out)
	if err != nil {
		return "", err
	}
	return string(b), nil
}

func StartOrResume(
	infoHash string,
	magnetUri string,
	torrentBytes []byte,
	saveDir string,
	selectedIndicesCsv string,
	sequential bool,
	webSeedsCsv string,
	extraTrackersCsv string,
) error {
	hash := strings.ToLower(strings.TrimSpace(infoHash))
	if hash == "" {
		return errors.New("missing infoHash")
	}

	eng.mu.Lock()
	cl := eng.client
	pc := eng.pieceCompletion
	if saveDir == "" {
		saveDir = eng.defaultSaveDir
	}
	trackers := mergeUnique(eng.extraTrackers, splitCSV(extraTrackersCsv))
	eng.mu.Unlock()

	if cl == nil {
		return errors.New("anacrolix client not started")
	}
	_ = os.MkdirAll(saveDir, 0o755)
	selected := parseIndexCSV(selectedIndicesCsv)
	webSeeds := splitCSV(webSeedsCsv)

	eng.mu.Lock()
	existing := eng.tasks[hash]
	eng.mu.Unlock()

	if existing != nil && existing.torrent != nil {
		t := existing.torrent
		eng.mu.Lock()
		existing.paused = false
		existing.errMsg = ""
		existing.sequential = sequential
		if len(selected) > 0 {
			existing.selectedIndices = selected
		}
		eng.mu.Unlock()
		if len(webSeeds) > 0 {
			t.AddWebSeeds(webSeeds)
		}
		if len(trackers) > 0 {
			t.AddTrackers([][]string{trackers})
		}
		t.AllowDataDownload()
		t.AllowDataUpload()
		if t.Info() != nil {
			applyFilePriorities(t, selected, true)
		}
		eng.mu.Lock()
		eng.applyPlaybackPriorityLocked()
		eng.mu.Unlock()
		return nil
	}

	var spec *torrent.TorrentSpec
	var err error
	if len(torrentBytes) > 0 {
		mi, loadErr := metainfo.Load(bytes.NewReader(torrentBytes))
		if loadErr == nil {
			spec, err = torrent.TorrentSpecFromMetaInfoErr(mi)
		} else {
			err = loadErr
		}
	}
	if spec == nil {
		raw := strings.TrimSpace(magnetUri)
		if raw == "" {
			raw = "magnet:?xt=urn:btih:" + hash
		}
		spec, err = torrent.TorrentSpecFromMagnetUri(raw)
		if err != nil {
			return err
		}
	}

	if len(trackers) > 0 {
		spec.Trackers = append(spec.Trackers, trackers)
	}
	if len(webSeeds) > 0 {
		spec.Webseeds = mergeUnique(spec.Webseeds, webSeeds)
	}
	if pc == nil {
		pc = storage.NewMapPieceCompletion()
	}
	spec.Storage = storage.NewFileOpts(storage.NewFileClientOpts{
		ClientBaseDir:   saveDir,
		PieceCompletion: pc,
		DisableMmap:     true,
		UsePartFiles:    g.Some(false),
		KeepFileModes:   true,
	})
	spec.DisallowDataDownload = false
	spec.DisallowDataUpload = false

	t, _, err := cl.AddTorrentSpec(spec)
	if err != nil {
		return err
	}

	mt := &managedTask{
		infoHash:        hash,
		torrent:         t,
		saveDir:         saveDir,
		selectedIndices: selected,
		sequential:      sequential,
		paused:          false,
		lastSampleMs:    time.Now().UnixMilli(),
	}

	eng.mu.Lock()
	eng.tasks[hash] = mt
	eng.applyPlaybackPriorityLocked()
	eng.mu.Unlock()

	go func() {
		select {
		case <-t.GotInfo():
			eng.mu.Lock()
			cur, ok := eng.tasks[hash]
			if !ok || cur.paused {
				eng.mu.Unlock()
				return
			}
			sel := cur.selectedIndices
			eng.mu.Unlock()
			applyFilePriorities(t, sel, true)
		case <-t.Closed():
		}
	}()

	return nil
}

func Pause(infoHash string) {
	hash := strings.ToLower(strings.TrimSpace(infoHash))
	eng.closeCursorsForHash(hash)
	eng.mu.Lock()
	mt := eng.tasks[hash]
	if mt != nil {
		mt.paused = true
		mt.dlSpeedBps = 0
		mt.ulSpeedBps = 0
		if mt.torrent != nil {
			mt.torrent.DisallowDataDownload()
			mt.torrent.DisallowDataUpload()
		}
	}
	eng.mu.Unlock()
}

func Remove(infoHash string, deleteFiles bool) {
	hash := strings.ToLower(strings.TrimSpace(infoHash))
	eng.closeCursorsForHash(hash)
	eng.mu.Lock()
	mt := eng.tasks[hash]
	delete(eng.tasks, hash)
	if eng.priorityHash == hash {
		eng.priorityHash = ""
		eng.burstYield = false
	}
	eng.mu.Unlock()

	if mt != nil && mt.torrent != nil {
		var pathsToDelete []string
		var rootDir string
		if deleteFiles && mt.torrent.Info() != nil {
			info := mt.torrent.Info()
			for _, f := range mt.torrent.Files() {
				pathsToDelete = append(pathsToDelete, filepath.Join(mt.saveDir, f.Path()))
			}
			if info.IsDir() && info.BestName() != "" {
				rootDir = filepath.Join(mt.saveDir, info.BestName())
			}
		}
		mt.torrent.Drop()
		if deleteFiles {
			for _, p := range pathsToDelete {
				_ = os.Remove(p)
			}
			if rootDir != "" {
				_ = os.RemoveAll(rootDir)
			}
		}
	}
}

func AddWebSeed(infoHash string, url string) {
	hash := strings.ToLower(strings.TrimSpace(infoHash))
	clean := strings.TrimSpace(url)
	if clean == "" {
		return
	}
	eng.mu.Lock()
	mt := eng.tasks[hash]
	eng.mu.Unlock()
	if mt != nil && mt.torrent != nil {
		mt.torrent.AddWebSeeds([]string{clean})
	}
}

func SetPlaybackPriority(infoHash string, burstYield bool) {
	hash := strings.ToLower(strings.TrimSpace(infoHash))
	eng.mu.Lock()
	eng.priorityHash = hash
	eng.burstYield = burstYield && hash != ""
	eng.applyPlaybackPriorityLocked()
	eng.mu.Unlock()
}

func GetTaskStatus(infoHash string) (string, error) {
	hash := strings.ToLower(strings.TrimSpace(infoHash))
	eng.mu.Lock()
	mt := eng.tasks[hash]
	eng.mu.Unlock()
	if mt == nil || mt.torrent == nil {
		return "", errors.New("task not found")
	}

	t := mt.torrent
	hasMeta := t.Info() != nil
	st := t.Stats()
	nowMs := time.Now().UnixMilli()

	var dlBps, ulBps int64
	eng.mu.Lock()
	dt := nowMs - mt.lastSampleMs
	curRead := st.BytesReadUsefulData.Int64()
	curWrite := st.BytesWrittenData.Int64()
	if mt.paused {
		dlBps = 0
		ulBps = 0
	} else if dt >= 250 {
		dRead := curRead - mt.lastReadBytes
		dWrite := curWrite - mt.lastWriteBytes
		if dRead < 0 {
			dRead = 0
		}
		if dWrite < 0 {
			dWrite = 0
		}
		dlBps = (dRead * 1000) / dt
		ulBps = (dWrite * 1000) / dt
		mt.lastReadBytes = curRead
		mt.lastWriteBytes = curWrite
		mt.lastSampleMs = nowMs
		mt.dlSpeedBps = dlBps
		mt.ulSpeedBps = ulBps
	} else {
		dlBps = mt.dlSpeedBps
		ulBps = mt.ulSpeedBps
	}
	selMap := mt.selectedIndices
	errMsg := mt.errMsg
	eng.mu.Unlock()

	var totalWanted, doneWanted int64
	var filesOut []statusFileJSON
	title := t.Name()

	if hasMeta {
		files := t.Files()
		filesOut = make([]statusFileJSON, 0, len(files))
		for idx, f := range files {
			selected := len(selMap) == 0 || selMap[idx]
			if len(selMap) == 0 {
				selected = f.Priority() != types.PiecePriorityNone
			}
			completed := f.BytesCompleted()
			sz := f.Length()
			if selected {
				totalWanted += sz
				doneWanted += completed
			}
			isVid := isVideoName(f.Path())
			filesOut = append(filesOut, statusFileJSON{
				Index:           idx,
				Path:            f.Path(),
				SizeBytes:       sz,
				DownloadedBytes: completed,
				Selected:        selected,
				IsVideo:         isVid,
				Playable:        isVid && isFilePlayableInternal(f),
			})
		}
		if totalWanted == 0 {
			totalWanted = t.Length()
			doneWanted = t.BytesCompleted()
		}
	}

	isFinished := hasMeta && totalWanted > 0 && doneWanted >= totalWanted
	res := taskStatusJSON{
		HasMetadata:      hasMeta,
		Title:            title,
		TotalBytes:       totalWanted,
		DownloadedBytes:  doneWanted,
		DownloadSpeedBps: dlBps,
		UploadSpeedBps:   ulBps,
		Peers:            st.ActivePeers,
		IsFinished:       isFinished,
		IsSeeding:        isFinished && t.Seeding(),
		ErrorMessage:     errMsg,
		Files:            filesOut,
	}
	b, err := json.Marshal(res)
	if err != nil {
		return "", err
	}
	return string(b), nil
}

func IsFilePlayable(infoHash string, fileIndex int) bool {
	f := findFile(infoHash, fileIndex)
	if f == nil {
		return false
	}
	return isFilePlayableInternal(f)
}

func GetFileSize(infoHash string, fileIndex int) int64 {
	f := findFile(infoHash, fileIndex)
	if f == nil {
		return 0
	}
	return f.Length()
}

func ResolveMediaFilePath(infoHash string, fileIndex int) string {
	hash := strings.ToLower(strings.TrimSpace(infoHash))
	eng.mu.Lock()
	mt := eng.tasks[hash]
	eng.mu.Unlock()
	if mt == nil || mt.torrent == nil || mt.torrent.Info() == nil {
		return ""
	}
	files := mt.torrent.Files()
	if fileIndex < 0 || fileIndex >= len(files) {
		return ""
	}
	return filepath.Join(mt.saveDir, files[fileIndex].Path())
}

func BoostFileForPlayback(infoHash string, fileIndex int) {
	f := findFile(infoHash, fileIndex)
	if f == nil {
		return
	}
	if f.Priority() == types.PiecePriorityNone {
		f.SetPriority(types.PiecePriorityNormal)
	}
	boostFileHeadTail(f)

	// Pre-warm responsive reader at offset 0 so metadata probes finish quickly
	cursor := eng.getOrCreateCursor(infoHash, fileIndex)
	cursor.mu.Lock()
	defer cursor.mu.Unlock()
	if cursor.reader == nil && !cursor.closed {
		r := f.NewReader()
		r.SetResponsive()
		r.SetReadahead(defaultReadahead)
		cursor.reader = r
		cursor.offset = 0
	}
}

func IsRangeLocallyReady(infoHash string, fileIndex int, startByte int64, length int) bool {
	f := findFile(infoHash, fileIndex)
	if f == nil || startByte < 0 || startByte >= f.Length() || length <= 0 {
		return false
	}
	t := f.Torrent()
	info := t.Info()
	if info == nil || info.PieceLength <= 0 {
		return false
	}
	endByte := startByte + int64(length) - 1
	if endByte >= f.Length() {
		endByte = f.Length() - 1
	}
	absStart := f.Offset() + startByte
	absEnd := f.Offset() + endByte
	firstPiece := int(absStart / info.PieceLength)
	lastPiece := int(absEnd / info.PieceLength)
	for p := firstPiece; p <= lastPiece; p++ {
		if !t.PieceState(p).Complete {
			return false
		}
	}
	return true
}

// ReadRange reads up to [length] bytes starting at [startByte] using anacrolix's responsive
// sub-piece Reader, returning as soon as the first chunk(s) at [startByte] arrive.
func ReadRange(infoHash string, fileIndex int, startByte int64, length int, timeoutMs int64) ([]byte, error) {
	f := findFile(infoHash, fileIndex)
	if f == nil {
		return nil, errors.New("file not ready")
	}
	fileSize := f.Length()
	if startByte < 0 || startByte >= fileSize || length <= 0 {
		return nil, io.EOF
	}
	if int64(length) > fileSize-startByte {
		length = int(fileSize - startByte)
	}
	if timeoutMs <= 0 {
		timeoutMs = 20_000
	}

	if f.Priority() == types.PiecePriorityNone {
		f.SetPriority(types.PiecePriorityNormal)
	}

	cursor := eng.getOrCreateCursor(infoHash, fileIndex)

	// Handle small tail probes (moov/cues) on an isolated ephemeral reader so they never disrupt
	// the main playback sequential cursor.
	cursor.mu.Lock()
	curOff := cursor.offset
	isTailProbe := fileSize > 8*1024*1024 &&
		startByte >= fileSize-4*1024*1024 &&
		curOff < fileSize-4*1024*1024 &&
		length <= 2*1024*1024
	if isTailProbe {
		cursor.mu.Unlock()
		pr := f.NewReader()
		defer pr.Close()
		pr.SetResponsive()
		pr.SetReadahead(512 * 1024)
		ctx, cancel := context.WithTimeout(context.Background(), time.Duration(timeoutMs)*time.Millisecond)
		defer cancel()
		pr.SetContext(ctx)
		if _, err := pr.Seek(startByte, io.SeekStart); err != nil {
			return nil, err
		}
		buf := make([]byte, length)
		n, err := pr.Read(buf)
		if n > 0 {
			return buf[:n], nil
		}
		return nil, err
	}

	// Cancel any superseded in-flight read on a seek jump
	if cursor.reader != nil && curOff != startByte && cursor.cancel != nil {
		cursor.cancel()
	}

	if cursor.reader == nil || curOff != startByte {
		if cursor.reader != nil {
			_ = cursor.reader.Close()
		}
		r := f.NewReader()
		r.SetResponsive()
		r.SetReadahead(defaultReadahead)
		if _, err := r.Seek(startByte, io.SeekStart); err != nil {
			_ = r.Close()
			cursor.reader = nil
			cursor.mu.Unlock()
			return nil, err
		}
		cursor.reader = r
		cursor.offset = startByte
	}

	r := cursor.reader
	ctx, cancel := context.WithTimeout(context.Background(), time.Duration(timeoutMs)*time.Millisecond)
	cursor.cancel = cancel
	cursor.mu.Unlock()

	defer cancel()
	r.SetContext(ctx)

	buf := make([]byte, length)
	n, err := r.Read(buf)

	cursor.mu.Lock()
	if cursor.reader == r && n > 0 {
		cursor.offset += int64(n)
	}
	cursor.mu.Unlock()

	if n > 0 {
		return buf[:n], nil
	}
	if err == nil {
		return nil, io.EOF
	}
	return nil, err
}

// CancelActiveStream cancels any currently blocked ReadRange call for the given task/file.
func CancelActiveStream(infoHash string, fileIndex int) {
	key := cursorKey(infoHash, fileIndex)
	eng.mu.Lock()
	c := eng.cursors[key]
	eng.mu.Unlock()
	if c == nil {
		return
	}
	c.mu.Lock()
	if c.cancel != nil {
		c.cancel()
	}
	c.mu.Unlock()
}

func (e *engine) getOrCreateCursor(infoHash string, fileIndex int) *streamCursor {
	key := cursorKey(infoHash, fileIndex)
	e.mu.Lock()
	defer e.mu.Unlock()
	c := e.cursors[key]
	if c == nil {
		c = &streamCursor{}
		e.cursors[key] = c
	}
	return c
}

func (e *engine) closeCursorsForHash(hash string) {
	prefix := strings.ToLower(hash) + ":"
	e.mu.Lock()
	var toClose []*streamCursor
	for k, c := range e.cursors {
		if strings.HasPrefix(k, prefix) {
			toClose = append(toClose, c)
			delete(e.cursors, k)
		}
	}
	e.mu.Unlock()
	for _, c := range toClose {
		c.closeAll()
	}
}

func (c *streamCursor) closeAll() {
	c.mu.Lock()
	c.closed = true
	if c.cancel != nil {
		c.cancel()
		c.cancel = nil
	}
	if c.reader != nil {
		_ = c.reader.Close()
		c.reader = nil
	}
	c.mu.Unlock()
}

func (e *engine) applyRateLimitersLocked() {
	e.globalDlLimiter = newLimiter(e.dlLimitKbps)
	e.globalUlLimiter = newLimiter(e.ulLimitKbps)
	for _, mt := range e.tasks {
		if mt.torrent != nil {
			mt.torrent.SetRateLimiters(e.globalDlLimiter, e.globalUlLimiter)
		}
	}
}

func (e *engine) applyPlaybackPriorityLocked() {
	if len(e.tasks) == 0 {
		return
	}
	bgCount := 0
	for h := range e.tasks {
		if e.priorityHash != "" && h != e.priorityHash {
			bgCount++
		}
	}
	bgConns := e.maxConns
	if e.priorityHash != "" && bgCount > 0 {
		div := bgCount + 2
		if div < 4 {
			div = 4
		}
		bgConns = e.maxConns / div
		if bgConns < 12 {
			bgConns = 12
		} else if bgConns > 48 {
			bgConns = 48
		}
	}

	var bgBurstLimiter *rate.Limiter
	if e.priorityHash != "" && e.burstYield {
		bps := 128 * 1024
		if e.dlLimitKbps > 0 {
			fifth := (e.dlLimitKbps * 1024) / 5
			if fifth < 32*1024 {
				fifth = 32 * 1024
			}
			if fifth < bps {
				bps = fifth
			}
		}
		bgBurstLimiter = rate.NewLimiter(rate.Limit(bps), bps*2)
	}

	for h, mt := range e.tasks {
		if mt.torrent == nil {
			continue
		}
		if e.priorityHash == "" || h == e.priorityHash {
			mt.torrent.SetMaxEstablishedConns(e.maxConns)
			mt.torrent.SetRateLimiters(e.globalDlLimiter, e.globalUlLimiter)
		} else {
			mt.torrent.SetMaxEstablishedConns(bgConns)
			if bgBurstLimiter != nil {
				mt.torrent.SetRateLimiters(bgBurstLimiter, e.globalUlLimiter)
			} else {
				mt.torrent.SetRateLimiters(e.globalDlLimiter, e.globalUlLimiter)
			}
		}
	}
}

func findFile(infoHash string, fileIndex int) *torrent.File {
	hash := strings.ToLower(strings.TrimSpace(infoHash))
	eng.mu.Lock()
	mt := eng.tasks[hash]
	eng.mu.Unlock()
	if mt == nil || mt.torrent == nil || mt.torrent.Info() == nil {
		return nil
	}
	files := mt.torrent.Files()
	if fileIndex < 0 || fileIndex >= len(files) {
		return nil
	}
	return files[fileIndex]
}

func applyFilePriorities(t *torrent.Torrent, selected map[int]bool, boostHeaders bool) {
	files := t.Files()
	if len(files) == 0 {
		return
	}
	if len(selected) == 0 {
		hasVideo := false
		for _, f := range files {
			if isVideoName(f.Path()) {
				hasVideo = true
				break
			}
		}
		var largestIdx int
		var largestSize int64 = -1
		for idx, f := range files {
			if f.Length() > largestSize {
				largestSize = f.Length()
				largestIdx = idx
			}
			if hasVideo {
				if isVideoName(f.Path()) {
					f.SetPriority(types.PiecePriorityNormal)
				} else {
					f.SetPriority(types.PiecePriorityNone)
				}
			}
		}
		if !hasVideo {
			for idx, f := range files {
				if idx == largestIdx {
					f.SetPriority(types.PiecePriorityNormal)
				} else {
					f.SetPriority(types.PiecePriorityNone)
				}
			}
		}
	} else {
		for idx, f := range files {
			if selected[idx] {
				f.SetPriority(types.PiecePriorityNormal)
			} else {
				f.SetPriority(types.PiecePriorityNone)
			}
		}
	}

	if boostHeaders {
		var target *torrent.File
		for _, f := range files {
			if f.Priority() != types.PiecePriorityNone && isVideoName(f.Path()) {
				if target == nil || f.Length() > target.Length() {
					target = f
				}
			}
		}
		if target != nil {
			boostFileHeadTail(target)
		}
	}
}

func boostFileHeadTail(f *torrent.File) {
	t := f.Torrent()
	info := t.Info()
	if info == nil || info.PieceLength <= 0 || f.Length() <= 0 {
		return
	}
	headSpan := headPlayableBytes
	if f.Length() < headSpan {
		headSpan = f.Length()
	}
	tailSpan := tailPlayableBytes
	if f.Length() < tailSpan {
		tailSpan = f.Length()
	}

	headBegin := int((f.Offset()) / info.PieceLength)
	headEnd := int((f.Offset() + headSpan - 1) / info.PieceLength)
	for p := headBegin; p <= headEnd && p < t.NumPieces(); p++ {
		if !t.PieceState(p).Complete {
			t.Piece(p).SetPriority(types.PiecePriorityHigh)
		}
	}

	tailStartByte := f.Offset() + f.Length() - tailSpan
	if tailStartByte < f.Offset() {
		tailStartByte = f.Offset()
	}
	tailBegin := int(tailStartByte / info.PieceLength)
	tailEnd := int((f.Offset() + f.Length() - 1) / info.PieceLength)
	for p := tailBegin; p <= tailEnd && p < t.NumPieces(); p++ {
		if !t.PieceState(p).Complete {
			t.Piece(p).SetPriority(types.PiecePriorityHigh)
		}
	}
}

func isFilePlayableInternal(f *torrent.File) bool {
	t := f.Torrent()
	info := t.Info()
	if info == nil || info.PieceLength <= 0 || f.Length() <= 0 {
		return false
	}
	if f.BytesCompleted() >= f.Length() {
		return true
	}
	headSpan := headPlayableBytes
	if f.Length() < headSpan {
		headSpan = f.Length()
	}
	tailSpan := tailPlayableBytes
	if f.Length() < tailSpan {
		tailSpan = f.Length()
	}

	headBegin := int(f.Offset() / info.PieceLength)
	headEnd := int((f.Offset() + headSpan - 1) / info.PieceLength)
	for p := headBegin; p <= headEnd && p < t.NumPieces(); p++ {
		if !t.PieceState(p).Complete {
			return false
		}
	}

	tailStartByte := f.Offset() + f.Length() - tailSpan
	if tailStartByte < f.Offset() {
		tailStartByte = f.Offset()
	}
	tailBegin := int(tailStartByte / info.PieceLength)
	tailEnd := int((f.Offset() + f.Length() - 1) / info.PieceLength)
	for p := tailBegin; p <= tailEnd && p < t.NumPieces(); p++ {
		if !t.PieceState(p).Complete {
			return false
		}
	}
	return true
}

func serializeTorrentInfo(t *torrent.Torrent, hash string) (string, error) {
	mi := t.Metainfo()
	var buf bytes.Buffer
	if err := mi.Write(&buf); err != nil {
		return "", err
	}
	files := t.Files()
	outFiles := make([]parsedFileJSON, 0, len(files))
	for idx, f := range files {
		outFiles = append(outFiles, parsedFileJSON{
			Index:     idx,
			Path:      f.Path(),
			SizeBytes: f.Length(),
			IsVideo:   isVideoName(f.Path()),
		})
	}
	out := parsedMetadataJSON{
		InfoHash:      hash,
		Title:         t.Name(),
		TotalBytes:    t.Length(),
		TorrentBase64: base64.StdEncoding.EncodeToString(buf.Bytes()),
		Files:         outFiles,
	}
	b, err := json.Marshal(out)
	if err != nil {
		return "", err
	}
	return string(b), nil
}

func cursorKey(infoHash string, fileIndex int) string {
	return fmt.Sprintf("%s:%d", strings.ToLower(strings.TrimSpace(infoHash)), fileIndex)
}

func newLimiter(kbps int) *rate.Limiter {
	if kbps <= 0 {
		return nil
	}
	bps := kbps * 1024
	burst := bps * 2
	if burst < 64*1024 {
		burst = 64 * 1024
	}
	return rate.NewLimiter(rate.Limit(bps), burst)
}

func splitCSV(raw string) []string {
	if strings.TrimSpace(raw) == "" {
		return nil
	}
	parts := strings.Split(raw, ",")
	seen := make(map[string]struct{}, len(parts))
	out := make([]string, 0, len(parts))
	for _, p := range parts {
		s := strings.TrimSpace(p)
		if s == "" {
			continue
		}
		if _, ok := seen[s]; ok {
			continue
		}
		seen[s] = struct{}{}
		out = append(out, s)
	}
	return out
}

func mergeUnique(a, b []string) []string {
	seen := make(map[string]struct{}, len(a)+len(b))
	out := make([]string, 0, len(a)+len(b))
	for _, list := range [][]string{a, b} {
		for _, s := range list {
			s = strings.TrimSpace(s)
			if s == "" {
				continue
			}
			if _, ok := seen[s]; ok {
				continue
			}
			seen[s] = struct{}{}
			out = append(out, s)
		}
	}
	return out
}

func parseIndexCSV(raw string) map[int]bool {
	out := make(map[int]bool)
	for _, p := range strings.Split(raw, ",") {
		p = strings.TrimSpace(p)
		if p == "" {
			continue
		}
		if idx, err := strconv.Atoi(p); err == nil && idx >= 0 {
			out[idx] = true
		}
	}
	return out
}

func isVideoName(path string) bool {
	lower := strings.ToLower(path)
	for _, ext := range []string{".mp4", ".mkv", ".avi", ".mov", ".wmv", ".flv", ".webm", ".m4v", ".ts", ".m2ts", ".rmvb"} {
		if strings.HasSuffix(lower, ext) {
			return true
		}
	}
	return false
}

// Keep unused http reference avoided cleanly if needed
var _ = http.StatusOK
