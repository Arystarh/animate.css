import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.Locale;
import javax.sound.sampled.AudioFormat;
import javax.sound.sampled.AudioInputStream;
import javax.sound.sampled.AudioSystem;
import javax.sound.sampled.DataLine;
import javax.sound.sampled.FloatControl;
import javax.sound.sampled.LineUnavailableException;
import javax.sound.sampled.SourceDataLine;
import javax.sound.sampled.UnsupportedAudioFileException;
import javazoom.jl.decoder.JavaLayerException;
import javazoom.jl.player.Player;

public class MP3Player {
    private SourceDataLine sourceDataLine;
    private Player mp3Player;
    private Thread playbackThread;
    private boolean isPlaying;
    private float volume = 1.0f;

    public MP3Player() {
        this.isPlaying = false;
    }

    public void playAudio(String filePath) {
        File audioFile = new File(filePath);

        if (!audioFile.exists()) {
            System.out.println("File not found: " + filePath);
            return;
        }

        String lowerPath = filePath.toLowerCase(Locale.ROOT);
        if (lowerPath.endsWith(".mp3")) {
            playMp3(audioFile);
            return;
        }

        playWav(audioFile);
    }

    private void playMp3(File audioFile) {
        try (InputStream inputStream = new FileInputStream(audioFile)) {
            mp3Player = new Player(inputStream);
            isPlaying = true;
            playbackThread = new Thread(() -> {
                try {
                    System.out.println("Playing MP3: " + audioFile.getAbsolutePath());
                    mp3Player.play();
                } catch (JavaLayerException e) {
                    System.out.println("MP3 playback error: " + e.getMessage());
                } finally {
                    isPlaying = false;
                    mp3Player = null;
                    playbackThread = null;
                    System.out.println("Playback finished");
                }
            });
            playbackThread.start();
        } catch (IOException e) {
            System.out.println("IO Error: " + e.getMessage());
        } catch (JavaLayerException e) {
            System.out.println("MP3 playback error: " + e.getMessage());
        }
    }

    private void playWav(File audioFile) {
        try (AudioInputStream audioInputStream = AudioSystem.getAudioInputStream(audioFile)) {
            AudioFormat format = audioInputStream.getFormat();
            DataLine.Info info = new DataLine.Info(SourceDataLine.class, format);

            if (!AudioSystem.isLineSupported(info)) {
                System.out.println("Audio format not supported by this system.");
                return;
            }

            sourceDataLine = (SourceDataLine) AudioSystem.getLine(info);
            sourceDataLine.open(format);
            sourceDataLine.start();
            applyVolume();
            isPlaying = true;

            System.out.println("Playing WAV: " + audioFile.getAbsolutePath());

            byte[] buffer = new byte[4096];
            int bytesRead;

            while ((bytesRead = audioInputStream.read(buffer)) != -1 && isPlaying) {
                sourceDataLine.write(buffer, 0, bytesRead);
            }

            sourceDataLine.drain();
            sourceDataLine.close();
            sourceDataLine = null;
            isPlaying = false;
            System.out.println("Playback finished");

        } catch (UnsupportedAudioFileException e) {
            System.out.println("Unsupported audio format: " + e.getMessage());
        } catch (IOException e) {
            System.out.println("IO Error: " + e.getMessage());
        } catch (LineUnavailableException e) {
            System.out.println("Line unavailable: " + e.getMessage());
        }
    }

    public void stop() {
        if (isPlaying) {
            isPlaying = false;
            if (mp3Player != null) {
                mp3Player.close();
                mp3Player = null;
            }
            if (sourceDataLine != null) {
                sourceDataLine.stop();
                sourceDataLine.close();
                sourceDataLine = null;
            }
            if (playbackThread != null) {
                playbackThread.interrupt();
            }
            System.out.println("Playback stopped");
        }
    }

    public boolean isPlaying() {
        return isPlaying;
    }

    public void setVolume(float volume) {
        this.volume = clamp(volume, 0.0f, 1.0f);
        if (sourceDataLine != null) {
            try {
                FloatControl volumeControl = (FloatControl) sourceDataLine.getControl(FloatControl.Type.MASTER_GAIN);
                float dB = (float) (Math.log10(Math.max(this.volume, 0.0001f)) * 20.0f);
                volumeControl.setValue(dB);
            } catch (IllegalArgumentException e) {
                System.out.println("Volume control is not available for this audio line.");
            }
        }
    }

    private void applyVolume() {
        setVolume(volume);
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

    private static void printUsage() {
        System.out.println("Usage: java -cp .;jlayer.jar MP3Player <path-to-audio-file>");
        System.out.println("Example: java -cp .;jlayer.jar MP3Player C:\\audio\\song.mp3");
        System.out.println("No audio file was found in the current folder.");
    }

    public static void main(String[] args) {
        MP3Player player = new MP3Player();

        if (args.length > 0) {
            player.playAudio(args[0]);
        } else {
            File defaultAudio = findDefaultAudioFile();
            if (defaultAudio != null) {
                player.playAudio(defaultAudio.getAbsolutePath());
            } else {
                printUsage();
            }
        }
    }
}