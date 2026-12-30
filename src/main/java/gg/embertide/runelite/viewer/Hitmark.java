package gg.embertide.runelite.viewer;

import java.awt.*;
import java.awt.image.BufferedImage;
import net.runelite.client.game.SpriteManager;
import static net.runelite.client.ui.FontManager.*;
import static java.lang.Math.*;

final class Hitmark {
	private final int[] parts = {-1,-1,-1,-1};
	private int font, color=0xffffff, dx, dy, baseline, fade=-1;
	private String format = "%1";
	int child=-1, mode=-1;
	double duration=1.4;

	Hitmark(byte[] data, int flags) {
		var in = new Definitions.In(data);
		for (int op; (op=in.u8())!=0;) {
			switch (op) {
				case 1: font=in.bigSmart2(); break;
				case 2: color=in.u24(); break;
				case 3: case 4: case 5: case 6: parts[op-3]=in.bigSmart2(); break;
				case 7: dx=(short) in.u16(); break;
				case 8: format=in.format(); break;
				case 9: duration=max(1, min(500, in.u16()))*.02; break;
				case 10: dy=(short) in.u16(); break;
				case 11: fade=0; break;
				case 12: mode=in.u8(); break;
				case 13: baseline=(short) in.u16(); break;
				case 14: fade=in.u16(); break;
				case 17: case 18:
					int bit=in.u16();
					in.u16();
					int selected=bit==10236 ? flags & 1 : bit==14196 ? flags >> 1 : -1;
					child = op==18 ? in.u16() : 65535;
					for (int i=0, n=in.u8(); i <= n; i++) {
						int id=in.u16();
						if (i == selected) child = id;
					}
					break;
				default: throw new IllegalArgumentException();
			}
		}
	}

	boolean paint(Graphics2D target, SpriteManager sprites, int x, int y, int amount, double age, double remaining) {
		var images = new BufferedImage[4];
		int[] w = new int[4];
		for (int i=0; i<4; i++) {
			if (parts[i]<0) continue;
			var image = ReplayHit.sprite(sprites,parts[i],0);
			if (image == null) return false;
			images[i] = image;
			w[i] = image.getWidth();
		}
		var g = (Graphics2D) target.create();
		try {
			if (fade>=0 && duration > fade*.02)
				g.setComposite(AlphaComposite.SrcOver.derive((float) min(1, remaining/(duration-fade*.02))));
			g.setFont(font==494 ? getRunescapeSmallFont() : font==496 ? getRunescapeBoldFont() : getRunescapeFont());
			String text = format.replace("%1", Integer.toString(amount));
			int width=g.getFontMetrics().stringWidth(text);
			int middle=w[2]==0 ? width : w[1]+w[3]==0 ? w[2] : w[2]*(1+width/w[2]);
			x += round(dx*age)-(w[0]+2+w[1]+middle+w[3])/2;
			y -= 12+round(dy*age);
			g.drawImage(images[0],x,y,null);
			x += w[0]+2;
			g.drawImage(images[1],x,y,null);
			x += w[1];
			if (w[2]>0) for (int i=0; i < middle; i += w[2]) g.drawImage(images[2], x+i, y, null);
			g.drawImage(images[3], x+middle, y, null);
			x += (middle-width)/2;
			y += 15+baseline;
			g.setColor(Color.BLACK);
			g.drawString(text, x+1, y+1);
			g.setColor(new Color(color));
			g.drawString(text,x,y);
			return true;
		} finally { g.dispose(); }
	}
}
