package gg.embertide.runelite;

import static gg.embertide.runelite.EmbertidePanel.help;
import java.nio.*;
import java.util.Arrays;
import java.util.concurrent.*;
import javax.sound.sampled.*;

final class MicrophoneCheck {
	interface Output { SourceDataLine line() throws LineUnavailableException; }

	private static final String SILENT="No mic signal";
	private static final String LOW="Mic too quiet";
	private static final String HIGH="Mic too loud";
	private static final String OK="Mic level OK";
	private final Output output;
	private volatile Trial trial;
	private volatile String message="";

	MicrophoneCheck(){ this(() -> AudioSystem.getSourceDataLine(Microphone.FORMAT)); }
	MicrophoneCheck(Output output){ this.output=output; }

	boolean active(){ return trial != null; }
	String message(){ return message; }

	String advice(){
		switch(message){
			case SILENT: return help("micSilent");
			case LOW: return help("micLow");
			case HIGH: return help("micHigh");
			case OK: return help("micOk");
			default: return null;
		}
	}

	synchronized void start(Microphone mic){
		if(active()) return;
		trial=new Trial(mic);
		message="Connecting…";
		mic.enable(false);
		mic.enable(true);
		trial.worker.execute(trial);
	}

	synchronized void cancel(){
		message="";
		if(!active()) return;
		trial.cancelled=true;
		trial.input.enable(false);
	}

	private final class Trial implements Runnable {
		final Microphone input;
		final ScheduledExecutorService worker=Executors.newSingleThreadScheduledExecutor(
			EmbertidePlugin.daemon("microphone check"));
		final byte[] pcm=new byte[30*Microphone.BYTES];
		volatile boolean cancelled;
		long start=System.nanoTime();
		int used, written;
		SourceDataLine speaker;

		Trial(Microphone input){ this.input=input; }

		@Override public void run(){
			if(cancelled){ finish(""); return; }
			try {
				if(speaker==null) record();
				else play();
			} catch(LineUnavailableException | RuntimeException failed){
				finish("Can't play test audio");
			}
		}

		void record() throws LineUnavailableException {
			var status=input.status();
			if(status==Microphone.Status.DENIED){ finish("Mic permission denied"); return; }
			if(status==Microphone.Status.UNAVAILABLE || status==Microphone.Status.RETRYING
				|| System.nanoTime()-start>15_000_000_000L){ finish("Mic unavailable"); return; }
			if(input.listening()) message="Speak now · " + (3-used/(10*Microphone.BYTES)) + " s";
			while(used<pcm.length){
				var block=input.poll();
				if(block==null){ worker.schedule(this,10,TimeUnit.MILLISECONDS); return; }
				used+=block.copyTo(pcm,used);
			}
			input.enable(false);
			if(cancelled){ finish(""); return; }
			message="Playing test…";
			speaker=output.line();
			speaker.open(Microphone.FORMAT,Microphone.BYTES);
			if(cancelled){ finish(""); return; }
			speaker.start();
			start=System.nanoTime();
			play();
		}

		// Queue only what fits so a stopped test can discard the remaining audio.
		void play(){
			if(System.nanoTime()-start>5_000_000_000L){ finish("Check audio output"); return; }
			int space=speaker.available() & ~1;
			if(written==used && space>=speaker.getBufferSize()){
				worker.schedule(() -> finish(diagnose(pcm)),150,TimeUnit.MILLISECONDS);
				return;
			}
			if(space>0 && written<used){
				int size=Math.min(space,used-written);
				int n=speaker.write(pcm,written,size);
				if(n<=0 || n>size || n%2!=0){ finish("Check audio output"); return; }
				written+=n;
			}
			worker.schedule(this,20,TimeUnit.MILLISECONDS);
		}

		void finish(String result){
			if(speaker!=null){
				try { speaker.flush(); } catch(RuntimeException ignored){ /* Disconnected. */ }
				try { speaker.close(); } catch(RuntimeException ignored){ result="Can't play test audio"; }
			}
			Arrays.fill(pcm,(byte) 0);
			worker.shutdown();
			synchronized (MicrophoneCheck.this){
				input.enable(false);
				message=cancelled ? "" : result;
				trial=null;
			}
		}
	}

	static String diagnose(byte[] pcm){
		ShortBuffer samples=ByteBuffer.wrap(pcm).order(ByteOrder.LITTLE_ENDIAN).asShortBuffer();
		boolean signal=false;
		int previous=0, run=0;
		while(samples.hasRemaining()){
			int value=samples.get();
			if(value!=0) signal=true;
			if(value == Short.MIN_VALUE || value == Short.MAX_VALUE){
				run=value == previous ? run+1 : 1;
				if(run>=3) return HIGH;
			}
			previous=value;
		}
		if(!signal) return SILENT;
		double db=Microphone.dbfs(pcm);
		if(db<-45) return LOW;
		return db>-3 ? HIGH : OK;
	}
}
