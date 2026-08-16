import java.awt.BorderLayout;
import java.awt.Dimension;
import java.awt.FlowLayout;
import java.awt.Font;
import java.io.*;
import java.util.Locale;
import javax.sound.sampled.AudioFormat;
import javax.sound.sampled.AudioInputStream;
import javax.sound.sampled.AudioSystem;
import javax.sound.sampled.DataLine;
import javax.sound.sampled.FloatControl;
import javax.sound.sampled.LineUnavailableException;
import javax.sound.sampled.SourceDataLine;
import javax.sound.sampled.UnsupportedAudioFileException;
import javax.swing.JButton;
import javax.swing.JFileChooser;
import javax.swing.JFrame;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.JSlider;
import javax.swing.SwingUtilities;
import javax.swing.filechooser.FileNameExtensionFilter;
import javazoom.jl.decoder.JavaLayerException;
import javazoom.jl.decoder.Bitstream;
import javazoom.jl.decoder.Decoder;
import javazoom.jl.decoder.Header;
import javazoom.jl.decoder.SampleBuffer;

public class MP3Player {
    private volatile SourceDataLine sourceDataLine;
    private volatile Thread playbackThread;
    private volatile boolean isPlaying;
    private volatile boolean stopRequested;
    private volatile InputStream currentInputStream;
    private float volume = 1.0f;

    private File currentAudioFile;
    private JLabel statusLabel;
    private JButton playButton;
    private JButton stopButton;
    private JSlider volumeSlider;

    public MP3Player() {
        this.isPlaying = false;
        this.stopRequested = false;
    }

    public void playAudio(String filePath) {
        if (filePath == null || filePath.trim().isEmpty()) {
            updateStatus("No file path provided.");
            return;
        }

        stop();

        File audioFile = new File(filePath.trim());
        if (!audioFile.exists()) {
            updateStatus("File not found: " + filePath);
            return;
        }

        if (!audioFile.isFile()) {
            updateStatus("The specified path is not a file: " + filePath);
            return;
        }

        currentAudioFile = audioFile;
        String lowerPath = filePath.toLowerCase(Locale.ROOT);
        if (lowerPath.endsWith(".mp3")) {
            playMp3(audioFile);
        } else if (lowerPath.endsWith(".wav")) {
            playWav(audioFile);
        } else {
            updateStatus("Unsupported audio format: " + filePath);
        }
    }

    private void playMp3(File audioFile) {
        stopRequested = false;
        isPlaying = true;
        updatePlaybackButtons(true);
        updateStatus("Preparing MP3 playback...");

        try {
            currentInputStream = new BufferedInputStream(new FileInputStream(audioFile));
            playbackThread = new Thread(() -> playMp3Internal(audioFile), "MP3-Playback-Thread");
            playbackThread.setDaemon(true);
            playbackThread.start();
        } catch (IOException e) {
            cleanupAfterPlayback();
            updateStatus("IO Error: " + e.getMessage());
        }
    }

    private void playMp3Internal(File audioFile) {
        Bitstream bitstream = null;
        try {
            bitstream = new Bitstream(currentInputStream);
            Decoder decoder = new Decoder();
            
            updateStatus("Playing MP3: " + audioFile.getName());
            
            Header header;
            boolean first = true;
            
            while ((header = bitstream.readFrame()) != null && !stopRequested) {
                try {
                    // На першому фреймі створюємо лінію аудіо
                    if (first) {
                        int sampleRate = header.frequency();
                        int channels = (header.mode() == Header.SINGLE_CHANNEL) ? 1 : 2;
                        
                        AudioFormat format = new AudioFormat(sampleRate, 16, channels, true, false);
                        DataLine.Info info = new DataLine.Info(SourceDataLine.class, format);
                        
                        if (!AudioSystem.isLineSupported(info)) {
                            updateStatus("Audio format not supported");
                            return;
                        }
                        
                        sourceDataLine = (SourceDataLine) AudioSystem.getLine(info);
                        sourceDataLine.open(format);
                        sourceDataLine.start();
                        applyVolume();
                        first = false;
                    }
                    
                    SampleBuffer sampleBuffer = (SampleBuffer) decoder.decodeFrame(header, bitstream);
                    
                    if (sampleBuffer != null) {
                        short[] samples = sampleBuffer.getBuffer();
                        int numSamples = sampleBuffer.getBufferLength();
                        
                        // Застосовуємо логарифмічну криву гучності до кожного зразка
                        // Це розтягує мале значення гучності, щоб затухання було плавнішим
                        float adjustedVolume = volume;
                        if (volume > 0.0f) {
                            adjustedVolume = (float) Math.pow(volume, 0.5);
                        }
                        
                        for (int i = 0; i < numSamples; i++) {
                            samples[i] = (short) (samples[i] * adjustedVolume);
                        }
                        
                        // Конвертуємо short[] в byte[]
                        byte[] pcmData = new byte[numSamples * 2];
                        int idx = 0;
                        for (int i = 0; i < numSamples; i++) {
                            pcmData[idx++] = (byte) (samples[i] & 0xFF);
                            pcmData[idx++] = (byte) ((samples[i] >> 8) & 0xFF);
                        }
                        
                        if (sourceDataLine != null) {
                            sourceDataLine.write(pcmData, 0, pcmData.length);
                        }
                    }
                } finally {
                    bitstream.closeFrame();
                }
            }
            
        } catch (JavaLayerException e) {
            if (!stopRequested) {
                updateStatus("MP3 Error: " + e.getMessage());
            }
        } catch (Exception e) {
            if (!stopRequested) {
                updateStatus("Error: " + e.getMessage());
            }
        } finally {
            try {
                if (bitstream != null) {
                    bitstream.close();
                }
            } catch (Exception ignored) {
            }
            closeWavLine();
            cleanupAfterPlayback();
            if (!stopRequested) {
                updateStatus("Playback finished");
            }
        }
    }

    private void playWav(File audioFile) {
        stopRequested = false;
        isPlaying = true;
        updatePlaybackButtons(true);
        updateStatus("Preparing WAV playback...");

        try (AudioInputStream audioInputStream = AudioSystem.getAudioInputStream(audioFile)) {
            AudioFormat format = audioInputStream.getFormat();
            DataLine.Info info = new DataLine.Info(SourceDataLine.class, format);

            if (!AudioSystem.isLineSupported(info)) {
                updateStatus("Audio format not supported by this system.");
                cleanupAfterPlayback();
                return;
            }

            sourceDataLine = (SourceDataLine) AudioSystem.getLine(info);
            sourceDataLine.open(format);
            sourceDataLine.start();
            applyVolume();

            updateStatus("Playing WAV: " + audioFile.getName());

            byte[] buffer = new byte[4096];
            int bytesRead;

            while (!stopRequested && (bytesRead = audioInputStream.read(buffer)) != -1) {
                if (bytesRead > 0) {
                    sourceDataLine.write(buffer, 0, bytesRead);
                }
            }
        } catch (UnsupportedAudioFileException e) {
            cleanupAfterPlayback();
            updateStatus("Unsupported audio format: " + e.getMessage());
        } catch (IOException e) {
            cleanupAfterPlayback();
            updateStatus("IO Error: " + e.getMessage());
        } catch (LineUnavailableException e) {
            cleanupAfterPlayback();
            updateStatus("Line unavailable: " + e.getMessage());
        } finally {
            closeWavLine();
            cleanupAfterPlayback();
            if (!stopRequested) {
                updateStatus("Playback finished");
            }
        }
    }

    public void stop() {
        if (!isPlaying && !stopRequested) {
            return;
        }

        stopRequested = true;

        SourceDataLine line = sourceDataLine;
        if (line != null) {
            try {
                line.stop();
            } catch (IllegalStateException ignored) {
            }
            try {
                line.close();
            } catch (IllegalStateException ignored) {
            }
            sourceDataLine = null;
        }

        Thread thread = playbackThread;
        if (thread != null) {
            thread.interrupt();
        }

        cleanupAfterPlayback();
        updatePlaybackButtons(false);
        updateStatus("Playback stopped");
    }

    public boolean isPlaying() {
        return isPlaying;
    }

    public void setVolume(float volume) {
        this.volume = clamp(volume, 0.0f, 1.0f);
        
        // Застосовуємо логарифмічну криву для природнішої сприйняття гучності
        // Формула: 20 * log10(volume) для діапазону -40dB до 0dB
        float adjustedVolume = this.volume;
        if (this.volume > 0.0f) {
            // Логарифмічна шкала: розтягує малі значення гучності
            adjustedVolume = (float) Math.pow(this.volume, 0.5);
        }
        
        // Для WAV застосовуємо гучність через FloatControl
        SourceDataLine line = sourceDataLine;
        if (line != null) {
            if (line.isControlSupported(FloatControl.Type.MASTER_GAIN)) {
                try {
                    FloatControl volumeControl = (FloatControl) line.getControl(FloatControl.Type.MASTER_GAIN);
                    float minGain = volumeControl.getMinimum();
                    float maxGain = volumeControl.getMaximum();
                    float dB = minGain + (maxGain - minGain) * adjustedVolume;
                    volumeControl.setValue(dB);
                } catch (Exception ignored) {
                }
            }
        }
    }

    private void applyVolume() {
        setVolume(volume);
    }

    private void closeWavLine() {
        SourceDataLine line = sourceDataLine;
        if (line != null) {
            try {
                line.drain();
            } catch (IllegalStateException ignored) {
            }
            try {
                line.stop();
            } catch (IllegalStateException ignored) {
            }
            try {
                line.close();
            } catch (IllegalStateException ignored) {
            }
            sourceDataLine = null;
        }
    }

    private void cleanupAfterPlayback() {
        isPlaying = false;
        stopRequested = false;
        playbackThread = null;
        sourceDataLine = null;
        
        InputStream inputStream = currentInputStream;
        if (inputStream != null) {
            try {
                inputStream.close();
            } catch (IOException ignored) {
            }
            currentInputStream = null;
        }
        updatePlaybackButtons(false);
    }

    private static float clamp(float value, float min, float max) {
        return Math.max(min, Math.min(max, value));
    }

    private static File findDefaultAudioFile() {
        File currentDir = new File(System.getProperty("user.dir"));
        File[] files = currentDir.listFiles();

        if (files == null) {
            return null;
        }

        for (File file : files) {
            if (file.isFile()) {
                String name = file.getName().toLowerCase(Locale.ROOT);
                if (name.endsWith(".mp3") || name.endsWith(".wav")) {
                    return file;
                }
            }
        }

        return null;
    }

    private void updateStatus(String message) {
        if (statusLabel != null) {
            SwingUtilities.invokeLater(() -> statusLabel.setText(message));
        } else {
            System.out.println(message);
        }
    }

    private void updatePlaybackButtons(boolean playing) {
        if (playButton != null && stopButton != null) {
            SwingUtilities.invokeLater(() -> {
                playButton.setEnabled(!playing);
                stopButton.setEnabled(playing);
            });
        }
    }

    private void createAndShowGui() {
        JFrame frame = new JFrame("MP3 Player");
        frame.setDefaultCloseOperation(JFrame.EXIT_ON_CLOSE);
        frame.setSize(480, 220);
        frame.setLocationRelativeTo(null);

        JPanel mainPanel = new JPanel(new BorderLayout(10, 10));
        mainPanel.setBorder(javax.swing.BorderFactory.createEmptyBorder(12, 12, 12, 12));

        JLabel titleLabel = new JLabel("Audio Player");
        titleLabel.setFont(new Font("Segoe UI", Font.BOLD, 18));
        mainPanel.add(titleLabel, BorderLayout.NORTH);

        JPanel controlsPanel = new JPanel(new FlowLayout(FlowLayout.CENTER, 10, 10));
        JButton openButton = new JButton("Open File");
        playButton = new JButton("Play");
        stopButton = new JButton("Stop");
        stopButton.setEnabled(false);

        openButton.addActionListener(e -> openAudioFile());
        playButton.addActionListener(e -> {
            if (currentAudioFile != null) {
                playAudio(currentAudioFile.getAbsolutePath());
            } else {
                updateStatus("Please open an audio file first.");
            }
        });
        stopButton.addActionListener(e -> stop());

        controlsPanel.add(openButton);
        controlsPanel.add(playButton);
        controlsPanel.add(stopButton);

        JPanel volumePanel = new JPanel(new BorderLayout(5, 0));
        JLabel volumeLabel = new JLabel("Volume");
        volumeSlider = new JSlider(0, 100, 100);
        volumeSlider.setPreferredSize(new Dimension(180, 30));
        volumeSlider.addChangeListener(e -> setVolume(volumeSlider.getValue() / 100.0f));
        volumePanel.add(volumeLabel, BorderLayout.WEST);
        volumePanel.add(volumeSlider, BorderLayout.CENTER);

        JPanel bottomPanel = new JPanel(new BorderLayout(8, 8));
        statusLabel = new JLabel("Ready");
        statusLabel.setFont(new Font("Segoe UI", Font.PLAIN, 12));
        bottomPanel.add(statusLabel, BorderLayout.CENTER);
        bottomPanel.add(volumePanel, BorderLayout.SOUTH);

        mainPanel.add(controlsPanel, BorderLayout.CENTER);
        mainPanel.add(bottomPanel, BorderLayout.SOUTH);

        frame.setContentPane(mainPanel);
        frame.setVisible(true);
    }

    private void openAudioFile() {
        JFileChooser fileChooser = new JFileChooser();
        fileChooser.setDialogTitle("Choose audio file");
        fileChooser.setFileFilter(new FileNameExtensionFilter("Audio files", "mp3", "wav"));

        int result = fileChooser.showOpenDialog(null);
        if (result == JFileChooser.APPROVE_OPTION) {
            currentAudioFile = fileChooser.getSelectedFile();
            updateStatus("Selected: " + currentAudioFile.getName());
        }
    }

    private static void printUsage() {
        System.out.println("Usage: java -cp .;jlayer.jar MP3Player <path-to-audio-file>");
        System.out.println("Example: java -cp .;jlayer.jar MP3Player C:\\audio\\song.mp3");
        System.out.println("No audio file was found in the current folder.");
    }

    public static void main(String[] args) {
        SwingUtilities.invokeLater(() -> {
            MP3Player player = new MP3Player();
            player.createAndShowGui();

            if (args.length > 0) {
                player.playAudio(args[0]);
            } else {
                File defaultAudio = findDefaultAudioFile();
                if (defaultAudio != null) {
                    player.currentAudioFile = defaultAudio;
                    player.playAudio(defaultAudio.getAbsolutePath());
                } else {
                    printUsage();
                }
            }
        });
    }
}