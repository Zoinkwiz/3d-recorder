package gg.embertide.runelite.viewer;

import com.google.gson.JsonArray;
import com.google.gson.JsonParser;
import java.util.Locale;
import java.util.ResourceBundle;

final class ViewerData {
	private static final ResourceBundle ART=ResourceBundle.getBundle("gg.embertide.runelite.viewer.art",Locale.ROOT);

	// Only fixed, bundled artwork is read here. These tables can load before plugin injection.
	private static JsonArray array(String key){
		return new JsonParser().parse(ART.getString(key)).getAsJsonArray();
	}

	static String[] strings(String key){
		var values=array(key);
		var result=new String[values.size()];
		for(int i=0; i<result.length; i++) result[i]=values.get(i).getAsString();
		return result;
	}

	static int[][] numbers(String key){
		var rows=array(key);
		var result=new int[rows.size()][];
		for(int i=0; i<result.length; i++){
			var row=rows.get(i).getAsJsonArray();
			result[i]=new int[row.size()];
			for(int j=0; j<row.size(); j++) result[i][j]=row.get(j).getAsInt();
		}
		return result;
	}
}
